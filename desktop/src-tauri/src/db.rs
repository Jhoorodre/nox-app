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
}
