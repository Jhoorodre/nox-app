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
    pub sources: Vec<RepoSource>,
    pub installed_at: String,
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
            "CREATE TABLE IF NOT EXISTS extension_repos (
                url TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                format TEXT NOT NULL,
                signing_key TEXT NOT NULL,
                added_at TEXT NOT NULL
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
                installed_at TEXT NOT NULL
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
            );",
        )
        .map_err(|e| format!("Erro criando schema SQLite: {e}"))?;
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
        let now = chrono::Utc::now().to_rfc3339();
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO extension_repos (url, name, format, signing_key, added_at)
             VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT(url) DO UPDATE SET name=?2, format=?3, signing_key=?4, added_at=?5",
            params![url, name, format, signing_key, now],
        )
        .map_err(|e| format!("Erro salvando repositório: {e}"))?;
        Ok(())
    }

    pub fn upsert_extension(&self, ext: &InstalledExtension) -> Result<(), String> {
        let sources_json =
            serde_json::to_string(&ext.sources).map_err(|e| format!("JSON error: {e}"))?;
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        conn.execute(
            "INSERT INTO installed_extensions (
                pkg_name, name, version_name, version_code, apk_sha256,
                trust_origin, jar_path, ext_class, repo_url, sources_json, installed_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
            ON CONFLICT(pkg_name) DO UPDATE SET
                name=?2, version_name=?3, version_code=?4, apk_sha256=?5,
                trust_origin=?6, jar_path=?7, ext_class=?8, repo_url=?9,
                sources_json=?10, installed_at=?11",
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
                ext.installed_at
            ],
        )
        .map_err(|e| format!("Erro salvando extensão: {e}"))?;
        Ok(())
    }

    pub fn list_extensions(&self) -> Result<Vec<InstalledExtension>, String> {
        let conn = self.conn.lock().map_err(|_| "DB lock poisoned")?;
        let mut stmt = conn
            .prepare(
                "SELECT pkg_name, name, version_name, version_code, apk_sha256,
                        trust_origin, jar_path, ext_class, repo_url, sources_json, installed_at
                 FROM installed_extensions ORDER BY name ASC",
            )
            .map_err(|e| format!("Erro preparando query: {e}"))?;
        let rows = stmt
            .query_map([], |row| {
                let sj: String = row.get(9)?;
                let sources: Vec<RepoSource> = serde_json::from_str(&sj).unwrap_or_default();
                Ok(InstalledExtension {
                    pkg_name: row.get(0)?,
                    name: row.get(1)?,
                    version_name: row.get(2)?,
                    version_code: row.get(3)?,
                    apk_sha256: row.get(4)?,
                    trust_origin: row.get(5)?,
                    jar_path: row.get(6)?,
                    ext_class: row.get(7)?,
                    repo_url: row.get(8)?,
                    sources,
                    installed_at: row.get(10)?,
                })
            })
            .map_err(|e| format!("Erro listando extensões: {e}"))?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r.map_err(|e| format!("Erro lendo linha: {e}"))?);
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
