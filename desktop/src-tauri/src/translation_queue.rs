//! Issue #111 — Dedicated Translation Queue, History, Adaptive Concurrency,
//! Disk-Verified Offline Translation Index, and Storage Breakdown for Project Nox Desktop.

use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet};
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use walkdir::WalkDir;

/// All 12 mandatory states required by R14 Parte 2 §22.1.
pub const VALID_STATES: &[&str] = &[
    "PENDING",
    "PREPARING",
    "EXTRACTING_OCR",
    "TRANSLATING",
    "RENDERING",
    "PAUSED",
    "WAITING_NETWORK",
    "WAITING_MODELS",
    "PARTIALLY_COMPLETED",
    "COMPLETED",
    "FAILED",
    "CANCELLED",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationQueueJobDto {
    pub id: String,
    pub work_title: String,
    pub work_url: String,
    pub chapter_name: String,
    pub chapter_url: String,
    pub source_id: String,
    pub source_lang: String,
    pub target_lang: String,
    pub engine: String,
    pub origin: String, // "MANUAL" | "AUTO_DOWNLOAD" | "RETRY"
    pub input_path: String,
    pub state: String,
    pub completed_pages: Vec<i64>,
    pub total_pages: i64,
    pub progress_pct: i64,
    pub priority: i64,
    pub order_index: i64,
    pub error_msg: String,
    pub started_at_ms: i64,
    pub created_at: String,
    pub updated_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationHistoryDto {
    pub id: String,
    pub work_title: String,
    pub chapter_name: String,
    pub source_lang: String,
    pub target_lang: String,
    pub engine: String,
    pub pages_completed: i64,
    pub total_pages: i64,
    pub result: String, // "COMPLETED" | "PARTIAL" | "FAILED" | "CANCELLED" | "SKIPPED"
    pub error_msg: String,
    pub duration_ms: i64,
    pub finished_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EnqueueTranslationRequest {
    pub work_title: String,
    pub work_url: Option<String>,
    pub chapter_name: String,
    pub chapter_url: Option<String>,
    pub source_id: Option<String>,
    pub source_lang: String,
    pub target_lang: String,
    pub engine: String,
    pub origin: Option<String>,
    pub input_path: Option<String>,
    pub total_pages: Option<i64>,
    pub priority: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkTranslationStatusDto {
    pub work_title: String,
    pub full_count: usize,
    pub partial_count: usize,
    pub total_known: usize,
    pub languages: Vec<String>,
    pub bytes: u64,
    pub status: String, // "NONE" | "PARTIAL" | "FULL" | "PENDING" | "FAILED"
    pub has_pending: bool,
    pub has_failed: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationStorageBreakdownDto {
    pub translations_bytes: u64,
    pub ocr_cache_bytes: u64,
    pub models_bytes: u64,
    pub temp_bytes: u64,
    pub orphan_files_count: usize,
    pub orphan_dirs_count: usize,
    pub incomplete_count: usize,
    pub by_work: Vec<Value>,
    pub by_language: Vec<Value>,
}

#[derive(Clone)]
pub struct TranslationQueueService {
    conn: Arc<Mutex<Connection>>,
    active_media_readers: Arc<AtomicUsize>,
    global_paused: Arc<AtomicBool>,
}

impl TranslationQueueService {
    pub fn open_shared(conn: Arc<Mutex<Connection>>) -> Result<Self, String> {
        {
            let c = conn.lock().map_err(|_| "DB lock poisoned")?;
            init_schema(&c)?;
        }
        let svc = Self {
            conn,
            active_media_readers: Arc::new(AtomicUsize::new(0)),
            global_paused: Arc::new(AtomicBool::new(false)),
        };
        let _ = svc.mark_interrupted_resumable();
        Ok(svc)
    }

    pub fn set_active_media_or_reader(&self, active: bool) {
        if active {
            self.active_media_readers.fetch_add(1, Ordering::Relaxed);
        } else {
            let _ = self
                .active_media_readers
                .fetch_update(Ordering::Relaxed, Ordering::Relaxed, |v| {
                    Some(v.saturating_sub(1))
                });
        }
    }

    /// Adaptive concurrency tuned to CPU cores, configured cap, and active reading/playback.
    pub fn compute_safe_concurrency(&self, configured: usize) -> usize {
        let cores = std::thread::available_parallelism()
            .map(|n| n.get())
            .unwrap_or(2);
        let auto_target = if cores <= 2 {
            1
        } else if cores <= 4 {
            2
        } else if cores <= 8 {
            3
        } else {
            4
        };
        let base = if configured == 0 {
            auto_target
        } else {
            configured.clamp(1, 8)
        };
        if self.active_media_readers.load(Ordering::Relaxed) > 0 {
            return 1;
        }
        base.min(cores.max(1)).clamp(1, 8)
    }

    pub fn is_paused(&self) -> bool {
        self.global_paused.load(Ordering::Relaxed)
    }

    pub fn enqueue(&self, req: EnqueueTranslationRequest) -> Result<TranslationQueueJobDto, String> {
        let work_title = req.work_title.trim().to_string();
        let chapter_name = req.chapter_name.trim().to_string();
        if work_title.is_empty() || chapter_name.is_empty() {
            return Err("Obra e capítulo são obrigatórios para enfileirar tradução.".into());
        }
        let now = chrono::Utc::now().to_rfc3339();
        let id = format!(
            "trq_{}_{}",
            sanitize_key(&work_title),
            sanitize_key(&chapter_name)
        );
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        // Deduplicate active/pending jobs for same work + chapter (Issue #111 T32)
        let existing: Option<TranslationQueueJobDto> = c
            .query_row(
                "SELECT id, work_title, work_url, chapter_name, chapter_url, source_id, source_lang, target_lang, engine, origin, input_path, state, completed_pages_json, total_pages, progress_pct, priority, order_index, error_msg, started_at_ms, created_at, updated_at
                 FROM translation_queue
                 WHERE id = ?1 AND state NOT IN ('COMPLETED', 'CANCELLED')",
                params![id],
                row_to_job,
            )
            .ok();
        if let Some(job) = existing {
            return Ok(job);
        }
        let next_order: i64 = c
            .query_row(
                "SELECT COALESCE(MAX(order_index), -1) + 1 FROM translation_queue",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let state = if self.is_paused() { "PAUSED" } else { "PENDING" };
        let total = req.total_pages.unwrap_or(0).max(0);
        let job = TranslationQueueJobDto {
            id: id.clone(),
            work_title,
            work_url: req.work_url.unwrap_or_default(),
            chapter_name,
            chapter_url: req.chapter_url.unwrap_or_default(),
            source_id: req.source_id.unwrap_or_default(),
            source_lang: req.source_lang.trim().to_string(),
            target_lang: req.target_lang.trim().to_string(),
            engine: req.engine.trim().to_string(),
            origin: req.origin.unwrap_or_else(|| "MANUAL".into()),
            input_path: req.input_path.unwrap_or_default(),
            state: state.to_string(),
            completed_pages: Vec::new(),
            total_pages: total,
            progress_pct: 0,
            priority: req.priority.unwrap_or(0),
            order_index: next_order,
            error_msg: String::new(),
            started_at_ms: 0,
            created_at: now.clone(),
            updated_at: now,
        };
        c.execute(
            "INSERT INTO translation_queue
             (id, work_title, work_url, chapter_name, chapter_url, source_id, source_lang, target_lang, engine, origin, input_path, state, completed_pages_json, total_pages, progress_pct, priority, order_index, error_msg, started_at_ms, created_at, updated_at)
             VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,'[]',?13,?14,?15,?16,'',0,?17,?18)
             ON CONFLICT(id) DO UPDATE SET
               state=excluded.state, error_msg='', updated_at=excluded.updated_at,
               source_lang=excluded.source_lang, target_lang=excluded.target_lang, engine=excluded.engine,
               input_path=excluded.input_path, total_pages=MAX(translation_queue.total_pages, excluded.total_pages)",
            params![
                job.id, job.work_title, job.work_url, job.chapter_name, job.chapter_url,
                job.source_id, job.source_lang, job.target_lang, job.engine, job.origin,
                job.input_path, job.state, job.total_pages, job.progress_pct, job.priority,
                job.order_index, job.created_at, job.updated_at
            ],
        )
        .map_err(|e| e.to_string())?;
        Ok(job)
    }

    pub fn list_queue(&self) -> Result<Vec<TranslationQueueJobDto>, String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut stmt = c
            .prepare(
                "SELECT id, work_title, work_url, chapter_name, chapter_url, source_id, source_lang, target_lang, engine, origin, input_path, state, completed_pages_json, total_pages, progress_pct, priority, order_index, error_msg, started_at_ms, created_at, updated_at
                 FROM translation_queue
                 ORDER BY order_index ASC, priority DESC, created_at ASC",
            )
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], row_to_job)
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r.map_err(|e| e.to_string())?);
        }
        Ok(out)
    }

    pub fn update_state(
        &self,
        id: &str,
        state: &str,
        error_msg: Option<&str>,
    ) -> Result<(), String> {
        let st = state.trim().to_ascii_uppercase();
        if !VALID_STATES.contains(&st.as_str()) {
            return Err(format!("Estado de tradução inválido: {state}"));
        }
        let now = chrono::Utc::now().to_rfc3339();
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        c.execute(
            "UPDATE translation_queue SET state=?1, error_msg=COALESCE(?2, error_msg), updated_at=?3 WHERE id=?4",
            params![st, error_msg, now, id],
        )
        .map_err(|e| e.to_string())?;
        if matches!(st.as_str(), "COMPLETED" | "FAILED" | "CANCELLED" | "PARTIALLY_COMPLETED") {
            let row = c.query_row(
                "SELECT work_title, chapter_name, source_lang, target_lang, engine, completed_pages_json, total_pages, error_msg, started_at_ms
                 FROM translation_queue WHERE id=?1",
                params![id],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, String>(3)?,
                        r.get::<_, String>(4)?,
                        r.get::<_, String>(5)?,
                        r.get::<_, i64>(6)?,
                        r.get::<_, String>(7)?,
                        r.get::<_, i64>(8)?,
                    ))
                },
            );
            if let Ok((wt, cn, sl, tl, eng, pages_json, total, emsg, started)) = row {
                let done_pages: Vec<i64> = serde_json::from_str(&pages_json).unwrap_or_default();
                let now_ms = chrono::Utc::now().timestamp_millis();
                let dur = if started > 0 { (now_ms - started).max(0) } else { 0 };
                let result = if st == "PARTIALLY_COMPLETED" { "PARTIAL" } else { st.as_str() };
                let entry = TranslationHistoryDto {
                    id: format!("hist-{}-{}", id, now_ms),
                    work_title: wt,
                    chapter_name: cn,
                    source_lang: sl,
                    target_lang: tl,
                    engine: eng,
                    pages_completed: done_pages.len() as i64,
                    total_pages: total,
                    result: result.into(),
                    error_msg: emsg,
                    duration_ms: dur,
                    finished_at: now,
                };
                let _ = record_history_locked(&c, &entry);
            }
        }
        Ok(())
    }

    pub fn mark_page_completed(&self, id: &str, page_index: i64, total_pages: i64) -> Result<(), String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let (pages_json, prev_total, started): (String, i64, i64) = c
            .query_row(
                "SELECT completed_pages_json, total_pages, started_at_ms FROM translation_queue WHERE id=?1",
                params![id],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .map_err(|e| e.to_string())?;
        let mut set: BTreeSet<i64> = serde_json::from_str(&pages_json).unwrap_or_default();
        set.insert(page_index);
        let eff_total = prev_total.max(total_pages);
        let pct = if eff_total > 0 {
            ((set.len() as i64 * 100) / eff_total).clamp(0, 100)
        } else {
            0
        };
        let eff_started = if started > 0 { started } else { chrono::Utc::now().timestamp_millis() };
        let vec: Vec<i64> = set.into_iter().collect();
        let next_json = serde_json::to_string(&vec).unwrap_or_else(|_| "[]".into());
        let now = chrono::Utc::now().to_rfc3339();
        c.execute(
            "UPDATE translation_queue SET completed_pages_json=?1, total_pages=?2, progress_pct=?3, started_at_ms=?4, updated_at=?5 WHERE id=?6",
            params![next_json, eff_total, pct, eff_started, now, id],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn pause_all(&self) -> Result<usize, String> {
        self.global_paused.store(true, Ordering::Relaxed);
        let now = chrono::Utc::now().to_rfc3339();
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute(
                "UPDATE translation_queue SET state='PAUSED', updated_at=?1
                 WHERE state IN ('PENDING','PREPARING','EXTRACTING_OCR','TRANSLATING','RENDERING','WAITING_NETWORK')",
                params![now],
            )
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    pub fn resume_all(&self) -> Result<usize, String> {
        self.global_paused.store(false, Ordering::Relaxed);
        let now = chrono::Utc::now().to_rfc3339();
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute(
                "UPDATE translation_queue SET state='PENDING', updated_at=?1
                 WHERE state IN ('PAUSED','PARTIALLY_COMPLETED','WAITING_MODELS','WAITING_NETWORK')",
                params![now],
            )
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    pub fn retry_failed(&self) -> Result<usize, String> {
        let now = chrono::Utc::now().to_rfc3339();
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute(
                "UPDATE translation_queue SET state='PENDING', error_msg='', updated_at=?1
                 WHERE state IN ('FAILED','CANCELLED')",
                params![now],
            )
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    pub fn cancel_all(&self) -> Result<usize, String> {
        let now = chrono::Utc::now().to_rfc3339();
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute(
                "UPDATE translation_queue SET state='CANCELLED', updated_at=?1
                 WHERE state NOT IN ('COMPLETED','CANCELLED')",
                params![now],
            )
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    pub fn clear_completed(&self) -> Result<usize, String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute(
                "DELETE FROM translation_queue WHERE state = 'COMPLETED'",
                [],
            )
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    pub fn move_job(&self, id: &str, delta: i64) -> Result<(), String> {
        let mut jobs = self.list_queue()?;
        let Some(pos) = jobs.iter().position(|j| j.id == id) else {
            return Ok(());
        };
        let target = (pos as i64 + delta).clamp(0, jobs.len().saturating_sub(1) as i64) as usize;
        if target == pos {
            return Ok(());
        }
        let item = jobs.remove(pos);
        jobs.insert(target, item);
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        for (idx, j) in jobs.iter().enumerate() {
            c.execute(
                "UPDATE translation_queue SET order_index=?1 WHERE id=?2",
                params![idx as i64, j.id],
            )
            .map_err(|e| e.to_string())?;
        }
        Ok(())
    }

    pub fn move_to_top(&self, id: &str) -> Result<(), String> {
        let mut jobs = self.list_queue()?;
        let Some(pos) = jobs.iter().position(|j| j.id == id) else {
            return Ok(());
        };
        if pos == 0 {
            return Ok(());
        }
        let mut item = jobs.remove(pos);
        let max_p = jobs.iter().map(|j| j.priority).max().unwrap_or(0);
        item.priority = max_p + 1;
        jobs.insert(0, item);
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        for (idx, j) in jobs.iter().enumerate() {
            c.execute(
                "UPDATE translation_queue SET order_index=?1, priority=?2 WHERE id=?3",
                params![idx as i64, j.priority, j.id],
            )
            .map_err(|e| e.to_string())?;
        }
        Ok(())
    }

    /// Crash/restart recovery: marks in-flight jobs as PENDING (preserving completed_pages checkpoints).
    pub fn mark_interrupted_resumable(&self) -> Result<usize, String> {
        let now = chrono::Utc::now().to_rfc3339();
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute(
                "UPDATE translation_queue
                 SET state = CASE WHEN completed_pages_json != '[]' THEN 'PARTIALLY_COMPLETED' ELSE 'PENDING' END,
                     error_msg = 'Interrompido ao reiniciar; progresso salvo para retomada.',
                     updated_at = ?1
                 WHERE state IN ('PREPARING','EXTRACTING_OCR','TRANSLATING','RENDERING')",
                params![now],
            )
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    pub fn record_history(&self, entry: &TranslationHistoryDto) -> Result<(), String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        record_history_locked(&c, entry)
    }

    pub fn list_history(&self) -> Result<Vec<TranslationHistoryDto>, String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut stmt = c
            .prepare(
                "SELECT id, work_title, chapter_name, source_lang, target_lang, engine, pages_completed, total_pages, result, error_msg, duration_ms, finished_at
                 FROM translation_history
                 ORDER BY finished_at DESC LIMIT 500",
            )
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], |r| {
                Ok(TranslationHistoryDto {
                    id: r.get(0)?,
                    work_title: r.get(1)?,
                    chapter_name: r.get(2)?,
                    source_lang: r.get(3)?,
                    target_lang: r.get(4)?,
                    engine: r.get(5)?,
                    pages_completed: r.get(6)?,
                    total_pages: r.get(7)?,
                    result: r.get(8)?,
                    error_msg: r.get(9)?,
                    duration_ms: r.get(10)?,
                    finished_at: r.get(11)?,
                })
            })
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r.map_err(|e| e.to_string())?);
        }
        Ok(out)
    }

    pub fn remove_history(&self, id: &str) -> Result<bool, String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute("DELETE FROM translation_history WHERE id=?1", params![id])
            .map_err(|e| e.to_string())?;
        Ok(n > 0)
    }

    /// Clears translation history rows ONLY. NEVER deletes translated files on disk!
    pub fn clear_history(&self) -> Result<usize, String> {
        let c = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let n = c
            .execute("DELETE FROM translation_history", [])
            .map_err(|e| e.to_string())?;
        Ok(n)
    }

    /// Disk-verified translation status per work (Issue #111 §22.5).
    /// A work is ONLY marked translated if a real non-empty translation artifact exists on disk.
    pub fn scan_verified_translations(
        &self,
        tr_dir: &Path,
        works: &[(String, usize)],
    ) -> Result<Vec<WorkTranslationStatusDto>, String> {
        let jobs = self.list_queue().unwrap_or_default();
        let files: Vec<(String, u64)> = if tr_dir.is_dir() {
            WalkDir::new(tr_dir)
                .max_depth(4)
                .into_iter()
                .filter_map(|e| e.ok())
                .filter(|e| e.file_type().is_file())
                .filter_map(|e| {
                    let fname = e.file_name().to_string_lossy().to_string();
                    let low = fname.to_ascii_lowercase();
                    if low.ends_with(".tmp") || low.ends_with(".part") {
                        return None;
                    }
                    let sz = e.metadata().map(|m| m.len()).unwrap_or(0);
                    if sz == 0 {
                        return None;
                    }
                    Some((fname, sz))
                })
                .collect()
        } else {
            Vec::new()
        };
        let mut out = Vec::with_capacity(works.len());
        for (title, total_known) in works {
            let tok = sanitize_key(title);
            let mut full_count = 0usize;
            let mut partial_count = 0usize;
            let mut bytes = 0u64;
            let mut langs: BTreeSet<String> = BTreeSet::new();
            for (fname, sz) in &files {
                let n = sanitize_key(fname);
                if !tok.is_empty() && n.contains(&tok) {
                    full_count += 1;
                    bytes += *sz;
                    if let Some(l) = extract_lang_tag(fname) {
                        langs.insert(l);
                    }
                }
            }
            let work_jobs: Vec<&TranslationQueueJobDto> = jobs
                .iter()
                .filter(|j| sanitize_key(&j.work_title) == tok && !tok.is_empty())
                .collect();
            let has_pending = work_jobs.iter().any(|j| {
                matches!(
                    j.state.as_str(),
                    "PENDING" | "PREPARING" | "EXTRACTING_OCR" | "TRANSLATING" | "RENDERING" | "WAITING_NETWORK" | "WAITING_MODELS" | "PAUSED"
                )
            });
            let has_failed = work_jobs.iter().any(|j| j.state == "FAILED");
            for j in &work_jobs {
                if j.state == "PARTIALLY_COMPLETED" {
                    partial_count += 1;
                }
                if j.state == "COMPLETED" && !j.target_lang.trim().is_empty() && full_count > 0 {
                    langs.insert(j.target_lang.trim().to_ascii_lowercase());
                }
            }
            let status = if full_count > 0 && *total_known > 0 && full_count >= *total_known {
                "FULL"
            } else if full_count > 0 || partial_count > 0 {
                "PARTIAL"
            } else if has_failed {
                "FAILED"
            } else if has_pending {
                "PENDING"
            } else {
                "NONE"
            };
            out.push(WorkTranslationStatusDto {
                work_title: title.clone(),
                full_count,
                partial_count,
                total_known: *total_known,
                languages: langs.into_iter().collect(),
                bytes,
                status: status.to_string(),
                has_pending,
                has_failed,
            });
        }
        Ok(out)
    }
}

pub fn get_translation_storage_breakdown(
    tr_dir: &Path,
    ocr_cache_dir: &Path,
    models_dir: &Path,
    known_jobs: &[TranslationQueueJobDto],
) -> TranslationStorageBreakdownDto {
    let mut translations_bytes = 0u64;
    let mut temp_bytes = 0u64;
    let mut orphan_files_count = 0usize;
    let mut orphan_dirs_count = 0usize;
    let mut by_work_map: BTreeMap<String, u64> = BTreeMap::new();
    let mut by_lang_map: BTreeMap<String, u64> = BTreeMap::new();

    if tr_dir.is_dir() {
        for entry in WalkDir::new(tr_dir).max_depth(4).into_iter().filter_map(|e| e.ok()) {
            let p = entry.path();
            if entry.file_type().is_dir() && p != tr_dir {
                if std::fs::read_dir(p).map(|mut it| it.next().is_none()).unwrap_or(false) {
                    orphan_dirs_count += 1;
                }
            } else if entry.file_type().is_file() {
                let fname = entry.file_name().to_string_lossy().to_string();
                let low = fname.to_ascii_lowercase();
                let sz = entry.metadata().map(|m| m.len()).unwrap_or(0);
                if low.ends_with(".tmp") || low.ends_with(".part") || sz == 0 {
                    temp_bytes += sz;
                    orphan_files_count += 1;
                } else {
                    translations_bytes += sz;
                    let rel = p.strip_prefix(tr_dir).unwrap_or(p);
                    let work_key = rel
                        .components()
                        .next()
                        .map(|c| c.as_os_str().to_string_lossy().to_string())
                        .unwrap_or_else(|| "Outros".into());
                    *by_work_map.entry(work_key).or_default() += sz;
                    let lang_key = extract_lang_tag(&fname).unwrap_or_else(|| "indefinido".into());
                    *by_lang_map.entry(lang_key).or_default() += sz;
                }
            }
        }
    }

    let incomplete_count = known_jobs
        .iter()
        .filter(|j| j.state == "PARTIALLY_COMPLETED" || j.state == "FAILED")
        .count();

    TranslationStorageBreakdownDto {
        translations_bytes,
        ocr_cache_bytes: dir_size(ocr_cache_dir),
        models_bytes: dir_size(models_dir),
        temp_bytes,
        orphan_files_count,
        orphan_dirs_count,
        incomplete_count,
        by_work: by_work_map
            .into_iter()
            .map(|(work, bytes)| json!({ "work": work, "bytes": bytes }))
            .collect(),
        by_language: by_lang_map
            .into_iter()
            .map(|(lang, bytes)| json!({ "lang": lang, "bytes": bytes }))
            .collect(),
    }
}

/// Safe cleanup: removes ONLY temp/orphan files inside `tr_dir` or `ocr_cache_dir`.
/// NEVER removes original downloaded chapters.
pub fn cleanup_translation_storage(
    tr_dir: &Path,
    ocr_cache_dir: &Path,
    target: &str,
) -> Result<Value, String> {
    let mut removed = 0usize;
    let mut freed = 0u64;
    match target {
        "temp_orphans" => {
            if tr_dir.is_dir() {
                let mut dirs = Vec::new();
                for e in WalkDir::new(tr_dir).max_depth(4).into_iter().filter_map(|e| e.ok()) {
                    let p = e.path().to_path_buf();
                    if e.file_type().is_file() {
                        let low = e.file_name().to_string_lossy().to_ascii_lowercase();
                        let sz = e.metadata().map(|m| m.len()).unwrap_or(0);
                        if low.ends_with(".tmp") || low.ends_with(".part") || sz == 0 {
                            if std::fs::remove_file(&p).is_ok() {
                                removed += 1;
                                freed += sz;
                            }
                        }
                    } else if e.file_type().is_dir() && p != tr_dir {
                        dirs.push(p);
                    }
                }
                dirs.reverse();
                for d in dirs {
                    if std::fs::read_dir(&d).map(|mut it| it.next().is_none()).unwrap_or(false) {
                        if std::fs::remove_dir(&d).is_ok() {
                            removed += 1;
                        }
                    }
                }
            }
        }
        "ocr_cache" => {
            if ocr_cache_dir.is_dir() {
                freed = dir_size(ocr_cache_dir);
                let _ = std::fs::remove_dir_all(ocr_cache_dir);
                let _ = std::fs::create_dir_all(ocr_cache_dir);
                removed = 1;
            }
        }
        other => return Err(format!("Alvo de limpeza inválido: {other}")),
    }
    Ok(json!({ "target": target, "removed": removed, "freedBytes": freed }))
}

fn dir_size(dir: &Path) -> u64 {
    if !dir.is_dir() {
        return 0;
    }
    WalkDir::new(dir)
        .into_iter()
        .filter_map(|e| e.ok())
        .filter(|e| e.file_type().is_file())
        .map(|e| e.metadata().map(|m| m.len()).unwrap_or(0))
        .sum()
}

fn sanitize_key(s: &str) -> String {
    s.trim()
        .to_ascii_lowercase()
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { '_' })
        .collect::<String>()
        .split('_')
        .filter(|p| !p.is_empty())
        .collect::<Vec<_>>()
        .join("_")
}

fn extract_lang_tag(fname: &str) -> Option<String> {
    let start = fname.find('[')?;
    let end = fname[start + 1..].find(']')?;
    let raw = fname[start + 1..start + 1 + end].trim().to_ascii_lowercase();
    if (2..=5).contains(&raw.len()) && raw.chars().all(|c| c.is_ascii_alphabetic() || c == '-') {
        Some(raw)
    } else {
        None
    }
}

fn row_to_job(r: &rusqlite::Row<'_>) -> rusqlite::Result<TranslationQueueJobDto> {
    let pages_json: String = r.get(12)?;
    let completed_pages: Vec<i64> = serde_json::from_str(&pages_json).unwrap_or_default();
    Ok(TranslationQueueJobDto {
        id: r.get(0)?,
        work_title: r.get(1)?,
        work_url: r.get(2)?,
        chapter_name: r.get(3)?,
        chapter_url: r.get(4)?,
        source_id: r.get(5)?,
        source_lang: r.get(6)?,
        target_lang: r.get(7)?,
        engine: r.get(8)?,
        origin: r.get(9)?,
        input_path: r.get(10)?,
        state: r.get(11)?,
        completed_pages,
        total_pages: r.get(13)?,
        progress_pct: r.get(14)?,
        priority: r.get(15)?,
        order_index: r.get(16)?,
        error_msg: r.get(17)?,
        started_at_ms: r.get(18)?,
        created_at: r.get(19)?,
        updated_at: r.get(20)?,
    })
}

fn record_history_locked(c: &Connection, entry: &TranslationHistoryDto) -> Result<(), String> {
    c.execute(
        "INSERT OR REPLACE INTO translation_history
         (id, work_title, chapter_name, source_lang, target_lang, engine, pages_completed, total_pages, result, error_msg, duration_ms, finished_at)
         VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12)",
        params![
            entry.id, entry.work_title, entry.chapter_name, entry.source_lang,
            entry.target_lang, entry.engine, entry.pages_completed, entry.total_pages,
            entry.result, entry.error_msg, entry.duration_ms, entry.finished_at
        ],
    )
    .map_err(|e| e.to_string())?;
    let _ = c.execute(
        "DELETE FROM translation_history WHERE id NOT IN (SELECT id FROM translation_history ORDER BY finished_at DESC LIMIT 1000)",
        [],
    );
    Ok(())
}

fn init_schema(conn: &Connection) -> Result<(), String> {
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS translation_queue (
            id TEXT PRIMARY KEY,
            work_title TEXT NOT NULL,
            work_url TEXT NOT NULL DEFAULT '',
            chapter_name TEXT NOT NULL,
            chapter_url TEXT NOT NULL DEFAULT '',
            source_id TEXT NOT NULL DEFAULT '',
            source_lang TEXT NOT NULL DEFAULT '',
            target_lang TEXT NOT NULL DEFAULT '',
            engine TEXT NOT NULL DEFAULT '',
            origin TEXT NOT NULL DEFAULT 'MANUAL',
            input_path TEXT NOT NULL DEFAULT '',
            state TEXT NOT NULL DEFAULT 'PENDING',
            completed_pages_json TEXT NOT NULL DEFAULT '[]',
            total_pages INTEGER NOT NULL DEFAULT 0,
            progress_pct INTEGER NOT NULL DEFAULT 0,
            priority INTEGER NOT NULL DEFAULT 0,
            order_index INTEGER NOT NULL DEFAULT 0,
            error_msg TEXT NOT NULL DEFAULT '',
            started_at_ms INTEGER NOT NULL DEFAULT 0,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_trq_order ON translation_queue(order_index ASC, priority DESC);
        CREATE TABLE IF NOT EXISTS translation_history (
            id TEXT PRIMARY KEY,
            work_title TEXT NOT NULL,
            chapter_name TEXT NOT NULL,
            source_lang TEXT NOT NULL DEFAULT '',
            target_lang TEXT NOT NULL DEFAULT '',
            engine TEXT NOT NULL DEFAULT '',
            pages_completed INTEGER NOT NULL DEFAULT 0,
            total_pages INTEGER NOT NULL DEFAULT 0,
            result TEXT NOT NULL DEFAULT 'COMPLETED',
            error_msg TEXT NOT NULL DEFAULT '',
            duration_ms INTEGER NOT NULL DEFAULT 0,
            finished_at TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_trh_finished ON translation_history(finished_at DESC);",
    )
    .map_err(|e| format!("Erro criando tabelas de fila de tradução: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mem_service() -> TranslationQueueService {
        let conn = Connection::open_in_memory().unwrap();
        TranslationQueueService::open_shared(Arc::new(Mutex::new(conn))).unwrap()
    }

    #[test]
    fn queue_dedup_reorder_pause_resume_recovery_and_history_isolation() {
        let svc = mem_service();
        let j1 = svc.enqueue(EnqueueTranslationRequest {
            work_title: "Obra A".into(), work_url: None,
            chapter_name: "Cap 01".into(), chapter_url: None,
            source_id: None, source_lang: "en".into(), target_lang: "pt-BR".into(),
            engine: "offline".into(), origin: None, input_path: None,
            total_pages: Some(10), priority: None,
        }).unwrap();
        let j1_dup = svc.enqueue(EnqueueTranslationRequest {
            work_title: "Obra A".into(), work_url: None,
            chapter_name: "Cap 01".into(), chapter_url: None,
            source_id: None, source_lang: "en".into(), target_lang: "pt-BR".into(),
            engine: "offline".into(), origin: None, input_path: None,
            total_pages: Some(10), priority: None,
        }).unwrap();
        assert_eq!(j1.id, j1_dup.id);
        let j2 = svc.enqueue(EnqueueTranslationRequest {
            work_title: "Obra B".into(), work_url: None,
            chapter_name: "Cap 02".into(), chapter_url: None,
            source_id: None, source_lang: "ja".into(), target_lang: "pt-BR".into(),
            engine: "offline".into(), origin: None, input_path: None,
            total_pages: Some(20), priority: None,
        }).unwrap();
        svc.move_to_top(&j2.id).unwrap();
        assert_eq!(svc.list_queue().unwrap()[0].id, j2.id);

        svc.update_state(&j2.id, "EXTRACTING_OCR", None).unwrap();
        svc.mark_page_completed(&j2.id, 0, 20).unwrap();
        svc.mark_page_completed(&j2.id, 1, 20).unwrap();
        let recovered = svc.mark_interrupted_resumable().unwrap();
        assert_eq!(recovered, 1);
        let after = svc.list_queue().unwrap();
        let rj2 = after.iter().find(|x| x.id == j2.id).unwrap();
        assert_eq!(rj2.state, "PARTIALLY_COMPLETED");
        assert_eq!(rj2.completed_pages, vec![0, 1]);
        assert_eq!(rj2.progress_pct, 10);

        // Adaptive concurrency throttles to 1 during active reading/video playback
        svc.set_active_media_or_reader(true);
        assert_eq!(svc.compute_safe_concurrency(4), 1);
        svc.set_active_media_or_reader(false);

        // History isolation
        let tmp = tempfile::tempdir().unwrap();
        let tr_file = tmp.path().join("Obra_A_Cap_01_[pt-BR].cbz");
        std::fs::write(&tr_file, b"cbzdata").unwrap();
        svc.record_history(&TranslationHistoryDto {
            id: "h1".into(), work_title: "Obra A".into(), chapter_name: "Cap 01".into(),
            source_lang: "en".into(), target_lang: "pt-BR".into(), engine: "offline".into(),
            pages_completed: 10, total_pages: 10, result: "COMPLETED".into(),
            error_msg: "".into(), duration_ms: 1200, finished_at: chrono::Utc::now().to_rfc3339(),
        }).unwrap();
        assert_eq!(svc.clear_history().unwrap(), 1);
        assert!(tr_file.exists(), "clearing history MUST NEVER delete translated files");
        let statuses = svc.scan_verified_translations(tmp.path(), &[("Obra A".into(), 1), ("Obra C".into(), 5)]).unwrap();
        assert_eq!(statuses[0].status, "FULL");
        assert_eq!(statuses[0].languages, vec!["pt-br"]);
        assert_eq!(statuses[1].status, "NONE");
    }

    #[test]
    fn temp_orphan_cleanup_preserves_valid_translations() {
        let tmp = tempfile::tempdir().unwrap();
        let valid = tmp.path().join("Manga_Ch1_[en].cbz");
        let part = tmp.path().join("Manga_Ch2.part");
        let empty = tmp.path().join("Manga_Ch3.cbz");
        let empty_dir = tmp.path().join("orphan_dir");
        std::fs::write(&valid, b"ok123").unwrap();
        std::fs::write(&part, b"tmp").unwrap();
        std::fs::write(&empty, b"").unwrap();
        std::fs::create_dir(&empty_dir).unwrap();
        let res = cleanup_translation_storage(tmp.path(), tmp.path(), "temp_orphans").unwrap();
        assert!(res["removed"].as_u64().unwrap() >= 3);
        assert!(valid.exists());
        assert!(!part.exists());
        assert!(!empty.exists());
        assert!(!empty_dir.exists());
    }
}
