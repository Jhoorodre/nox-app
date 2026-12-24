use crate::repo::RepoSource;
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use std::path::Path;
use std::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledExtension {
    pub pkg_name: String,
    pub name: String,
    pub version_name: String,
    pub version_code: i64,
    pub apk_sha256: String,
    pub trust_origin: String,
    pub jar_path: String,
    pub ext_class: String,
    pub repo_url: String,
    #[serde(default)]
    pub icon_url: String,
    #[serde(default)]
    pub icon_path: String,
    #[serde(default = "default_media_type")]
    pub media_type: String,
    #[serde(default)]
    pub is_nsfw: bool,
    #[serde(default)]
    pub bridge_sha256: String,
    #[serde(default)]
    pub converter_version: i64,
    pub sources: Vec<RepoSource>,
    pub installed_at: String,
}

/// Returns true only when `avail` is genuinely newer than `inst`.
/// Prevents infinite update loops on Aniyomi v2 indexes where `anime.pb` encodes
/// `version_code = lib_ver * 100000 + manifest_vc` (e.g. `1600007`) while the APK
/// `AndroidManifest.xml` reports `versionCode = 7` for the exact same `version_name` (`16.7`).
pub fn is_extension_update_available(inst_vc: i64, inst_vn: &str, avail_vc: i64, avail_vn: &str) -> bool {
    let iv = inst_vn.trim();
    let av = avail_vn.trim();
    if !iv.is_empty() && !av.is_empty() && iv == av {
        return false;
    }
    if avail_vc <= inst_vc {
        return false;
    }
    if avail_vc >= 100_000 && inst_vc < 100_000 && (avail_vc % 100_000) == inst_vc {
        return false;
    }
    true
}

fn default_media_type() -> String {
    "manga".to_string()
}

pub fn infer_extension_media_type(pkg_name: &str, repo_url: &str, ext_class: &str, hint: &str) -> String {
    let pkg = pkg_name.to_ascii_lowercase();
    let repo = repo_url.to_ascii_lowercase();
    let cls = ext_class.to_ascii_lowercase();
    let h = hint.to_ascii_lowercase();
    if pkg.contains("animeextension") || repo.contains("anime-extensoes") || cls.contains("animeextension") || h == "anime" {
        "anime".to_string()
    } else if repo.contains("novel-extensoes") || repo.contains("lnreader") || cls == "novel-js" || h == "novel" {
        "novel".to_string()
    } else {
        "manga".to_string()
    }
}

pub struct AppDb {
    conn: Mutex<Connection>,
}

impl AppDb {
    pub fn open(path: &Path) -> Result<Self, String> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent).map_err(|e| format!("Erro criando diretório DB: {e}"))?;
        }
        let conn = Connection::open(path).map_err(|e| format!("Erro abrindo SQLite: {e}"))?;
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
            PRAGMA synchronous = NORMAL;
            PRAGMA cache_size = -4000;
            PRAGMA temp_store = MEMORY;
            CREATE TABLE IF NOT EXISTS extension_repos (
                url TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                format TEXT NOT NULL,
                signing_key TEXT NOT NULL,
                media_type TEXT NOT NULL DEFAULT 'manga',
                extension_count INTEGER NOT NULL DEFAULT 0,
                added_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS repo_catalog_cache (
                repo_url TEXT PRIMARY KEY,
                media_type TEXT NOT NULL DEFAULT 'manga',
                catalog_json TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS reading_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content_type TEXT NOT NULL,
                manga_title TEXT NOT NULL,
                manga_url TEXT NOT NULL,
                chapter_name TEXT NOT NULL,
                chapter_url TEXT NOT NULL,
                source_pkg TEXT NOT NULL,
                source_id TEXT NOT NULL,
                cover_url TEXT,
                page_index INTEGER NOT NULL DEFAULT 0,
                read_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS installed_extensions (
                pkg_name TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                version_name TEXT NOT NULL,
                version_code INTEGER NOT NULL,
                apk_sha256 TEXT NOT NULL,
                trust_origin TEXT NOT NULL,
                jar_path TEXT NOT NULL,
                ext_class TEXT NOT NULL,
                repo_url TEXT NOT NULL,
                sources_json TEXT NOT NULL,
                installed_at TEXT NOT NULL,
                icon_url TEXT NOT NULL DEFAULT '',
                icon_path TEXT NOT NULL DEFAULT '',
                media_type TEXT NOT NULL DEFAULT 'manga',
                is_nsfw INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS library_items (
                stable_id TEXT PRIMARY KEY,
                content_type TEXT NOT NULL,
                source_id INTEGER NOT NULL,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                author TEXT,
                cover_url TEXT,
                category TEXT NOT NULL DEFAULT 'Default',
                favorite INTEGER NOT NULL DEFAULT 1,
                chapters_read INTEGER NOT NULL DEFAULT 0,
                chapters_total INTEGER NOT NULL DEFAULT 0,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS external_repos (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                format TEXT NOT NULL,
                url TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                item_count INTEGER NOT NULL DEFAULT 0,
                added_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS app_settings (
                key TEXT PRIMARY KEY,
                value_json TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS tracker_accounts (
                service_id TEXT PRIMARY KEY,
                service_name TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '',
                connected INTEGER NOT NULL DEFAULT 0,
                updated_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS work_trackers (
                id TEXT PRIMARY KEY,
                work_key TEXT NOT NULL,
                service_id TEXT NOT NULL,
                remote_title TEXT NOT NULL,
                remote_id TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'reading',
                progress INTEGER NOT NULL DEFAULT 0,
                total_units INTEGER NOT NULL DEFAULT 0,
                score REAL NOT NULL DEFAULT 0,
                started_at TEXT NOT NULL DEFAULT '',
                finished_at TEXT NOT NULL DEFAULT '',
                updated_at TEXT NOT NULL,
                UNIQUE(work_key, service_id)
            );",
        )
        .map_err(|e| format!("Erro criando schema SQLite: {e}"))?;
        // Safe schema migrations for existing Marco 1/3/4 databases
        let _ = conn.execute("ALTER TABLE extension_repos ADD COLUMN media_type TEXT NOT NULL DEFAULT 'manga'", []);
        let _ = conn.execute("ALTER TABLE extension_repos ADD COLUMN extension_count INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE installed_extensions ADD COLUMN icon_url TEXT NOT NULL DEFAULT ''", []);
        let _ = conn.execute("ALTER TABLE installed_extensions ADD COLUMN icon_path TEXT NOT NULL DEFAULT ''", []);
        let _ = conn.execute("ALTER TABLE installed_extensions ADD COLUMN media_type TEXT NOT NULL DEFAULT 'manga'", []);
        let _ = conn.execute("ALTER TABLE installed_extensions ADD COLUMN is_nsfw INTEGER NOT NULL DEFAULT 0", []);
        let _ = conn.execute("ALTER TABLE installed_extensions ADD COLUMN bridge_sha256 TEXT NOT NULL DEFAULT ''", []);
        let _ = conn.execute("ALTER TABLE installed_extensions ADD COLUMN converter_version INTEGER NOT NULL DEFAULT 0", []);
        // Reclassify legacy installed extensions safely by pkg_name / repo_url / ext_class
        let _ = conn.execute(
            "UPDATE installed_extensions SET media_type = 'anime'
             WHERE media_type != 'anime' AND (
                 lower(pkg_name) LIKE '%animeextension%' OR
                 lower(repo_url) LIKE '%anime-extensoes%' OR
                 lower(ext_class) LIKE '%animeextension%'
             )",
            [],
        );
        let _ = conn.execute(
            "UPDATE installed_extensions SET media_type = 'novel'
             WHERE media_type != 'novel' AND (
                 lower(repo_url) LIKE '%novel-extensoes%' OR
                 lower(repo_url) LIKE '%lnreader%' OR
                 lower(ext_class) = 'novel-js'
             )",
            [],
        );
        let _ = conn.execute(
            "UPDATE extension_repos SET media_type = 'anime' WHERE lower(url) LIKE '%anime-extensoes%'",
            [],
        );
        let _ = conn.execute(
            "UPDATE extension_repos SET media_type = 'novel' WHERE lower(url) LIKE '%novel-extensoes%' OR lower(url) LIKE '%lnreader%'",
            [],
        );
        let _ = conn.execute(
            "UPDATE repo_catalog_cache SET media_type = 'anime' WHERE lower(repo_url) LIKE '%anime-extensoes%'",
            [],
        );
        let _ = conn.execute(
            "UPDATE repo_catalog_cache SET media_type = 'novel' WHERE lower(repo_url) LIKE '%novel-extensoes%' OR lower(repo_url) LIKE '%lnreader%'",
            [],
        );
        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    pub fn upsert_repo(
        &self,
        url: &str,
        name: &str,
        format: &str,
        signing_key: &str,
    ) -> Result<(), String> {
        self.upsert_repo_full(url, name, format, signing_key, "manga", 0)
    }

    pub fn upsert_repo_full(
        &self,
        url: &str,
        name: &str,
        format: &str,
        signing_key: &str,
        media_type: &str,
        extension_count: usize,
    ) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO extension_repos (url, name, format, signing_key, media_type, extension_count, added_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT(url) DO UPDATE SET name=?2, format=?3, signing_key=?4, media_type=?5, extension_count=?6, added_at=?7",
            params![url, name, format, signing_key, media_type, extension_count as i64, now],
        )
        .map_err(|e| format!("Erro salvando repositório: {e}"))?;
        Ok(())
    }

    pub fn list_repos(&self, media_type: Option<&str>) -> Result<Vec<ExtensionRepoMeta>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mapper = |r: &rusqlite::Row<'_>| {
            Ok(ExtensionRepoMeta {
                url: r.get(0)?,
                name: r.get(1)?,
                format: r.get(2)?,
                signing_key: r.get(3)?,
                media_type: r.get(4)?,
                extension_count: r.get(5)?,
                added_at: r.get(6)?,
            })
        };
        let mut out = Vec::new();
        if let Some(mt) = media_type {
            let mut stmt = conn
                .prepare("SELECT url, name, format, signing_key, media_type, extension_count, added_at FROM extension_repos WHERE media_type=?1 ORDER BY name ASC")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map(params![mt], mapper).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        } else {
            let mut stmt = conn
                .prepare("SELECT url, name, format, signing_key, media_type, extension_count, added_at FROM extension_repos ORDER BY name ASC")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map([], mapper).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        }
        Ok(out)
    }

    pub fn remove_repo(&self, url: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute("DELETE FROM extension_repos WHERE url=?1", params![url]).map_err(|e| e.to_string())?;
        conn.execute("DELETE FROM repo_catalog_cache WHERE repo_url=?1", params![url]).map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn save_repo_catalog_cache(&self, repo_url: &str, media_type: &str, catalog_json: &str) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO repo_catalog_cache (repo_url, media_type, catalog_json, updated_at)
             VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT(repo_url) DO UPDATE SET media_type=?2, catalog_json=?3, updated_at=?4",
            params![repo_url, media_type, catalog_json, now],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn load_repo_catalog_caches(&self, media_type: Option<&str>) -> Result<Vec<String>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut out = Vec::new();
        if let Some(mt) = media_type {
            let mut stmt = conn
                .prepare("SELECT catalog_json FROM repo_catalog_cache WHERE media_type=?1 ORDER BY updated_at DESC")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map(params![mt], |r| r.get::<_, String>(0)).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        } else {
            let mut stmt = conn
                .prepare("SELECT catalog_json FROM repo_catalog_cache ORDER BY updated_at DESC")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map([], |r| r.get::<_, String>(0)).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        }
        Ok(out)
    }

    pub fn record_history(&self, item: &HistoryEntryDto) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "DELETE FROM reading_history WHERE manga_url=?1 AND chapter_url=?2",
            params![item.manga_url, item.chapter_url],
        ).ok();
        conn.execute(
            "INSERT INTO reading_history (content_type, manga_title, manga_url, chapter_name, chapter_url, source_pkg, source_id, cover_url, page_index, read_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
            params![
                item.content_type, item.manga_title, item.manga_url, item.chapter_name,
                item.chapter_url, item.source_pkg, item.source_id, item.cover_url,
                item.page_index, now
            ],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn list_history(&self, content_type: Option<&str>) -> Result<Vec<HistoryEntryDto>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mapper = |r: &rusqlite::Row<'_>| {
            Ok(HistoryEntryDto {
                content_type: r.get(0)?,
                manga_title: r.get(1)?,
                manga_url: r.get(2)?,
                chapter_name: r.get(3)?,
                chapter_url: r.get(4)?,
                source_pkg: r.get(5)?,
                source_id: r.get(6)?,
                cover_url: r.get(7)?,
                page_index: r.get(8)?,
                read_at: r.get(9)?,
            })
        };
        let mut out = Vec::new();
        if let Some(ct) = content_type {
            let mut stmt = conn
                .prepare("SELECT content_type, manga_title, manga_url, chapter_name, chapter_url, source_pkg, source_id, cover_url, page_index, read_at FROM reading_history WHERE content_type=?1 ORDER BY read_at DESC LIMIT 200")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map(params![ct], mapper).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        } else {
            let mut stmt = conn
                .prepare("SELECT content_type, manga_title, manga_url, chapter_name, chapter_url, source_pkg, source_id, cover_url, page_index, read_at FROM reading_history ORDER BY read_at DESC LIMIT 200")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map([], mapper).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        }
        Ok(out)
    }

    pub fn remove_library_item(&self, stable_id: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute("DELETE FROM library_items WHERE stable_id=?1", params![stable_id])
            .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn upsert_extension(&self, ext: &InstalledExtension) -> Result<(), String> {
        let sources_json =
            serde_json::to_string(&ext.sources).map_err(|e| format!("JSON error: {e}"))?;
        let media = infer_extension_media_type(&ext.pkg_name, &ext.repo_url, &ext.ext_class, &ext.media_type);
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO installed_extensions (
                pkg_name, name, version_name, version_code, apk_sha256,
                trust_origin, jar_path, ext_class, repo_url, sources_json, installed_at,
                icon_url, icon_path, media_type, is_nsfw, bridge_sha256, converter_version
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17)
            ON CONFLICT(pkg_name) DO UPDATE SET
                name=?2, version_name=?3, version_code=?4, apk_sha256=?5,
                trust_origin=?6, jar_path=?7, ext_class=?8, repo_url=?9,
                sources_json=?10, installed_at=?11, icon_url=?12, icon_path=?13,
                media_type=?14, is_nsfw=?15, bridge_sha256=?16, converter_version=?17",
            params![
                ext.pkg_name,
                ext.name,
                ext.version_name,
                ext.version_code,
                ext.apk_sha256,
                ext.trust_origin,
                ext.jar_path,
                ext.ext_class,
                ext.repo_url,
                sources_json,
                ext.installed_at,
                ext.icon_url,
                ext.icon_path,
                media,
                if ext.is_nsfw { 1i64 } else { 0i64 },
                ext.bridge_sha256,
                ext.converter_version
            ],
        )
        .map_err(|e| format!("Erro salvando extensão: {e}"))?;
        Ok(())
    }

    pub fn list_extensions(&self) -> Result<Vec<InstalledExtension>, String> {
        self.list_extensions_by_media(None)
    }

    pub fn list_extensions_by_media(&self, media_type: Option<&str>) -> Result<Vec<InstalledExtension>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mapper = |row: &rusqlite::Row<'_>| {
            let sj: String = row.get(9)?;
            let sources: Vec<RepoSource> = serde_json::from_str(&sj).unwrap_or_default();
            let pkg_name: String = row.get(0)?;
            let repo_url: String = row.get(8)?;
            let ext_class: String = row.get(7)?;
            let raw_media: String = row.get(13).unwrap_or_else(|_| "manga".into());
            Ok(InstalledExtension {
                media_type: infer_extension_media_type(&pkg_name, &repo_url, &ext_class, &raw_media),
                pkg_name,
                name: row.get(1)?,
                version_name: row.get(2)?,
                version_code: row.get(3)?,
                apk_sha256: row.get(4)?,
                trust_origin: row.get(5)?,
                jar_path: row.get(6)?,
                ext_class,
                repo_url,
                sources,
                installed_at: row.get(10)?,
                icon_url: row.get(11).unwrap_or_default(),
                icon_path: row.get(12).unwrap_or_default(),
                is_nsfw: row.get::<_, i64>(14).unwrap_or(0) != 0,
                bridge_sha256: row.get(15).unwrap_or_default(),
                converter_version: row.get(16).unwrap_or(0),
            })
        };
        let mut out = Vec::new();
        if let Some(mt) = media_type {
            let mut stmt = conn
                .prepare(
                    "SELECT pkg_name, name, version_name, version_code, apk_sha256,
                            trust_origin, jar_path, ext_class, repo_url, sources_json, installed_at,
                            icon_url, icon_path, media_type, is_nsfw, bridge_sha256, converter_version
                     FROM installed_extensions WHERE media_type = ?1 ORDER BY name ASC",
                )
                .map_err(|e| format!("Erro preparando query: {e}"))?;
            let rows = stmt.query_map(params![mt], mapper).map_err(|e| format!("Erro listando extensões: {e}"))?;
            for r in rows { out.push(r.map_err(|e| format!("Erro lendo linha: {e}"))?); }
        } else {
            let mut stmt = conn
                .prepare(
                    "SELECT pkg_name, name, version_name, version_code, apk_sha256,
                            trust_origin, jar_path, ext_class, repo_url, sources_json, installed_at,
                            icon_url, icon_path, media_type, is_nsfw, bridge_sha256, converter_version
                     FROM installed_extensions ORDER BY name ASC",
                )
                .map_err(|e| format!("Erro preparando query: {e}"))?;
            let rows = stmt.query_map([], mapper).map_err(|e| format!("Erro listando extensões: {e}"))?;
            for r in rows { out.push(r.map_err(|e| format!("Erro lendo linha: {e}"))?); }
        }
        Ok(out)
    }

    pub fn get_extension(&self, pkg_name: &str) -> Result<InstalledExtension, String> {
        self.list_extensions()?
            .into_iter()
            .find(|e| e.pkg_name == pkg_name)
            .ok_or_else(|| format!("Extensão não instalada: {pkg_name}"))
    }

    pub fn remove_extension(&self, pkg_name: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "DELETE FROM installed_extensions WHERE pkg_name = ?1",
            params![pkg_name],
        )
        .map_err(|e| format!("Erro removendo extensão: {e}"))?;
        Ok(())
    }

    pub fn upsert_library_item(
        &self,
        item: &LibraryItemDto,
    ) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO library_items (
                stable_id, content_type, source_id, url, title, author, cover_url,
                category, favorite, chapters_read, chapters_total, updated_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
            ON CONFLICT(stable_id) DO UPDATE SET
                title=?5, author=?6, cover_url=?7, category=?8, favorite=?9,
                chapters_read=?10, chapters_total=?11, updated_at=?12",
            params![
                item.stable_id,
                item.content_type,
                item.source_id,
                item.url,
                item.title,
                item.author,
                item.cover_url,
                item.category,
                item.favorite as i64,
                item.chapters_read,
                item.chapters_total,
                now
            ],
        )
        .map_err(|e| format!("Erro salvando obra na biblioteca: {e}"))?;
        Ok(())
    }

    pub fn list_library_items(&self, content_type: Option<&str>) -> Result<Vec<LibraryItemDto>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let (sql, filter) = match content_type {
            Some(ct) => (
                "SELECT stable_id, content_type, source_id, url, title, author, cover_url, category, favorite, chapters_read, chapters_total, updated_at FROM library_items WHERE content_type=?1 ORDER BY title ASC",
                Some(ct.to_string()),
            ),
            None => (
                "SELECT stable_id, content_type, source_id, url, title, author, cover_url, category, favorite, chapters_read, chapters_total, updated_at FROM library_items ORDER BY title ASC",
                None,
            ),
        };
        let mut stmt = conn.prepare(sql).map_err(|e| e.to_string())?;
        let mapper = |r: &rusqlite::Row<'_>| {
            Ok(LibraryItemDto {
                stable_id: r.get(0)?,
                content_type: r.get(1)?,
                source_id: r.get(2)?,
                url: r.get(3)?,
                title: r.get(4)?,
                author: r.get(5)?,
                cover_url: r.get(6)?,
                category: r.get(7)?,
                favorite: r.get::<_, i64>(8)? != 0,
                chapters_read: r.get(9)?,
                chapters_total: r.get(10)?,
                updated_at: r.get(11)?,
            })
        };
        let mut out = Vec::new();
        if let Some(ct) = filter {
            let rows = stmt.query_map(params![ct], mapper).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        } else {
            let rows = stmt.query_map([], mapper).map_err(|e| e.to_string())?;
            for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        }
        Ok(out)
    }

    pub fn upsert_external_repo(&self, repo: &ExternalRepoDto) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO external_repos (id, name, format, url, enabled, item_count, added_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT(id) DO UPDATE SET name=?2, format=?3, url=?4, enabled=?5, item_count=?6",
            params![repo.id, repo.name, repo.format, repo.url, repo.enabled as i64, repo.item_count, now],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn list_external_repos(&self) -> Result<Vec<ExternalRepoDto>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut stmt = conn
            .prepare("SELECT id, name, format, url, enabled, item_count, added_at FROM external_repos ORDER BY name ASC")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], |r| {
                Ok(ExternalRepoDto {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    format: r.get(2)?,
                    url: r.get(3)?,
                    enabled: r.get::<_, i64>(4)? != 0,
                    item_count: r.get(5)?,
                    added_at: r.get(6)?,
                })
            })
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        Ok(out)
    }

    pub fn toggle_external_repo(&self, id: &str, enabled: bool) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute("UPDATE external_repos SET enabled=?2 WHERE id=?1", params![id, enabled as i64])
            .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn remove_external_repo(&self, id: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute("DELETE FROM external_repos WHERE id=?1", params![id])
            .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn set_setting(&self, key: &str, value_json: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO app_settings (key, value_json) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value_json=?2",
            params![key, value_json],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn get_setting(&self, key: &str) -> Result<Option<String>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        match conn.query_row("SELECT value_json FROM app_settings WHERE key=?1", params![key], |r| r.get(0)) {
            Ok(v) => Ok(Some(v)),
            Err(rusqlite::Error::QueryReturnedNoRows) => Ok(None),
            Err(e) => Err(e.to_string()),
        }
    }

    pub fn list_tracker_accounts(&self) -> Result<Vec<TrackerAccountDto>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut stmt = conn
            .prepare("SELECT service_id, service_name, username, connected, updated_at FROM tracker_accounts ORDER BY service_name ASC")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], |r| {
                Ok(TrackerAccountDto {
                    service_id: r.get(0)?,
                    service_name: r.get(1)?,
                    username: r.get(2)?,
                    connected: r.get::<_, i64>(3)? != 0,
                    updated_at: r.get(4)?,
                })
            })
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        Ok(out)
    }

    pub fn upsert_tracker_account(&self, service_id: &str, service_name: &str, username: &str, connected: bool) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO tracker_accounts (service_id, service_name, username, connected, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT(service_id) DO UPDATE SET service_name=?2, username=?3, connected=?4, updated_at=?5",
            params![service_id, service_name, username, connected as i64, now],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn delete_tracker_account(&self, service_id: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute("DELETE FROM tracker_accounts WHERE service_id=?1", params![service_id])
            .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn list_work_trackers(&self, work_key: &str) -> Result<Vec<WorkTrackerDto>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut stmt = conn
            .prepare("SELECT id, work_key, service_id, remote_title, remote_id, status, progress, total_units, score, started_at, finished_at, updated_at FROM work_trackers WHERE work_key=?1 ORDER BY service_id ASC")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map(params![work_key], |r| {
                Ok(WorkTrackerDto {
                    id: r.get(0)?,
                    work_key: r.get(1)?,
                    service_id: r.get(2)?,
                    remote_title: r.get(3)?,
                    remote_id: r.get(4)?,
                    status: r.get(5)?,
                    progress: r.get(6)?,
                    total_units: r.get(7)?,
                    score: r.get(8)?,
                    started_at: r.get(9)?,
                    finished_at: r.get(10)?,
                    updated_at: r.get(11)?,
                })
            })
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows { out.push(r.map_err(|e| e.to_string())?); }
        Ok(out)
    }

    pub fn upsert_work_tracker(&self, item: &WorkTrackerDto) -> Result<(), String> {
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO work_trackers (id, work_key, service_id, remote_title, remote_id, status, progress, total_units, score, started_at, finished_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
             ON CONFLICT(work_key, service_id) DO UPDATE SET
               remote_title=?4, remote_id=?5, status=?6, progress=?7, total_units=?8, score=?9, started_at=?10, finished_at=?11, updated_at=?12",
            params![
                item.id, item.work_key, item.service_id, item.remote_title, item.remote_id,
                item.status, item.progress, item.total_units, item.score,
                item.started_at, item.finished_at, now
            ],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }

    pub fn delete_work_tracker(&self, work_key: &str, service_id: &str) -> Result<(), String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "DELETE FROM work_trackers WHERE work_key=?1 AND service_id=?2",
            params![work_key, service_id],
        )
        .map_err(|e| e.to_string())?;
        Ok(())
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerAccountDto {
    pub service_id: String,
    pub service_name: String,
    pub username: String,
    pub connected: bool,
    pub updated_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkTrackerDto {
    pub id: String,
    pub work_key: String,
    pub service_id: String,
    pub remote_title: String,
    pub remote_id: String,
    pub status: String,
    pub progress: i64,
    pub total_units: i64,
    pub score: f64,
    pub started_at: String,
    pub finished_at: String,
    pub updated_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LibraryItemDto {
    pub stable_id: String,
    pub content_type: String,
    pub source_id: i64,
    pub url: String,
    pub title: String,
    pub author: Option<String>,
    pub cover_url: Option<String>,
    pub category: String,
    pub favorite: bool,
    pub chapters_read: i64,
    pub chapters_total: i64,
    pub updated_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExternalRepoDto {
    pub id: String,
    pub name: String,
    pub format: String,
    pub url: String,
    pub enabled: bool,
    pub item_count: i64,
    pub added_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtensionRepoMeta {
    pub url: String,
    pub name: String,
    pub format: String,
    pub signing_key: String,
    pub media_type: String,
    pub extension_count: i64,
    pub added_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryEntryDto {
    pub content_type: String,
    pub manga_title: String,
    pub manga_url: String,
    pub chapter_name: String,
    pub chapter_url: String,
    pub source_pkg: String,
    pub source_id: String,
    pub cover_url: Option<String>,
    pub page_index: i64,
    pub read_at: String,
}

#[cfg(test)]
mod tests {
    use super::is_extension_update_available;

    #[test]
    fn prevents_infinite_update_on_aniyomi_encoded_version_code() {
        // AnimesFHD v16.7: anime.pb has 1600007, manifest has 7
        assert!(!is_extension_update_available(7, "16.7", 1600007, "16.7"));
        assert!(!is_extension_update_available(7, "", 1600007, "16.7"));
        assert!(!is_extension_update_available(1600007, "16.7", 1600007, "16.7"));
        // RedeToons v16.8: anime.pb has 1600008, manifest has 8
        assert!(!is_extension_update_available(8, "16.8", 1600008, "16.8"));
        // Real version bumps MUST still trigger update
        assert!(is_extension_update_available(1600007, "16.7", 1600008, "16.8"));
        assert!(is_extension_update_available(7, "16.7", 1600008, "16.8"));
        assert!(is_extension_update_available(10, "1.6.1", 11, "1.6.2"));
        // Downgrade never triggers update
        assert!(!is_extension_update_available(1600008, "16.8", 1600007, "16.7"));
    }
}
