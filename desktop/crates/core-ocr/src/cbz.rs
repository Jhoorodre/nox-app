use std::fs::File;
use std::io::Write;
use std::path::Path;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

/// Exports rendered translated page images into a valid CBZ archive.
pub fn export_translated_cbz(pages: &[(String, Vec<u8>)], dest: &Path) -> Result<u64, String> {
    if let Some(parent) = dest.parent() {
        std::fs::create_dir_all(parent).map_err(|e| format!("Erro criando dir CBZ: {e}"))?;
    }
    let tmp = dest.with_extension("cbz.tmp");
    let file = File::create(&tmp).map_err(|e| format!("Erro criando CBZ tmp: {e}"))?;
    let mut zw = ZipWriter::new(file);
    let opts = SimpleFileOptions::default().compression_method(zip::CompressionMethod::Stored);
    for (name, bytes) in pages {
        let safe = name
            .replace("..", "")
            .trim_start_matches('/')
            .to_string();
        zw.start_file(safe, opts).map_err(|e| format!("Erro zip start_file: {e}"))?;
        zw.write_all(bytes).map_err(|e| format!("Erro zip write: {e}"))?;
    }
    zw.finish().map_err(|e| format!("Erro finalizando CBZ: {e}"))?;
    std::fs::rename(&tmp, dest).map_err(|e| format!("Erro movendo CBZ final: {e}"))?;
    std::fs::metadata(dest)
        .map(|m| m.len())
        .map_err(|e| format!("Erro lendo tamanho CBZ: {e}"))
}
