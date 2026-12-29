use nox_core_ocr::{
    detect_language_progressive, export_translated_cbz, render_translated_page, LanguageDecision,
    PpOcrEngine,
};
use std::path::Path;
use std::time::Instant;

#[test]
fn golden_063_real_ppocrv6_pipeline() {
    let manifest_dir = Path::new(env!("CARGO_MANIFEST_DIR"));
    let res_root = manifest_dir.join("../../src-tauri/resources");
    let det = res_root.join("ocr/det/inference.onnx");
    let rec = res_root.join("ocr/rec/inference.onnx");
    let yml = res_root.join("ocr/rec/inference.yml");
    let ort_lib = res_root.join("ocr/libonnxruntime.so.1.20.1");
    let font_path = res_root.join("fonts/comic_neue_bold.ttf");
    let Ok(golden_env) = std::env::var("NOX_OCR_GOLDEN_DIR") else {
        eprintln!("Skipping golden_063 test: NOX_OCR_GOLDEN_DIR not set");
        return;
    };
    let golden_dir = Path::new(&golden_env);
    let out_env = std::env::var("NOX_OCR_OUT_DIR")
        .unwrap_or_else(|_| std::env::temp_dir().join("nox-golden-ocr").to_string_lossy().into_owned());
    let out_dir = Path::new(&out_env);

    if !det.is_file() || !ort_lib.is_file() || !golden_dir.is_dir() {
        eprintln!("Skipping golden_063 test: staged models or golden dir absent");
        return;
    }
    let _ = std::fs::create_dir_all(out_dir);

    let t_load = Instant::now();
    let mut engine = PpOcrEngine::load_with_ort_lib(&det, &rec, &yml, Some(&ort_lib))
        .expect("Failed to load PP-OCRv6 with ONNX Runtime 1.20.1");
    let load_ms = t_load.elapsed().as_secs_f64() * 1000.0;

    let samples = [
        ("17_manhwa_omniscient_reader_ch1_p1.png", false),
        ("21_manhwa_solo_leveling_ch1_p8.png", false),
        ("06_manga_kagurabachi_ch1_p11.png", true),
    ];

    let font_bytes = std::fs::read(&font_path).expect("font read failed");
    let mut report_items = Vec::new();
    let mut cbz_pages = Vec::new();
    let mut total_regions = 0usize;

    for (fname, is_rtl) in samples {
        let p = golden_dir.join(fname);
        if !p.is_file() {
            continue;
        }
        let img = image::ImageReader::open(&p)
            .expect("open golden image")
            .with_guessed_format()
            .expect("guess image format")
            .decode()
            .expect("decode golden image");
        let rgb = img.to_rgb8();
        let (w, h) = rgb.dimensions();

        let t0 = Instant::now();
        let mut regions = engine.recognize_page(&rgb, is_rtl).expect("recognize_page failed");
        let ocr_ms = t0.elapsed().as_secs_f64() * 1000.0;
        total_regions += regions.len();

        let joined: String = regions
            .iter()
            .map(|r| r.source_text.as_str())
            .collect::<Vec<_>>()
            .join(" ");
        let verdict = detect_language_progressive(&joined, "pt-BR", None);

        for r in &mut regions {
            r.translated_text = format!("[PT-BR] {}", r.source_text);
        }

        let rgba = img.to_rgba8();
        let t_ren = Instant::now();
        let rendered = render_translated_page(&rgba, &regions, &font_bytes).expect("render failed");
        let render_ms = t_ren.elapsed().as_secs_f64() * 1000.0;

        let mut png_bytes = Vec::new();
        rendered
            .write_to(
                &mut std::io::Cursor::new(&mut png_bytes),
                image::ImageFormat::Png,
            )
            .expect("encode rendered png");
        assert!(!png_bytes.is_empty());

        let after_path = out_dir.join(format!("after_{fname}"));
        std::fs::write(&after_path, &png_bytes).expect("write after png");
        cbz_pages.push((fname.to_string(), png_bytes));

        let sample_texts: Vec<&str> = regions.iter().take(6).map(|r| r.source_text.as_str()).collect();
        report_items.push(serde_json::json!({
            "file": fname,
            "dimensions": [w, h],
            "isRtl": is_rtl,
            "ocrMs": (ocr_ms * 10.0).round() / 10.0,
            "renderMs": (render_ms * 10.0).round() / 10.0,
            "regionsCount": regions.len(),
            "detectedLang": verdict.detected_lang,
            "decision": verdict.decision,
            "confidence": verdict.confidence,
            "sampleTexts": sample_texts,
        }));
    }

    let cbz_path = out_dir.join("golden_sample_translated.cbz");
    let cbz_size = export_translated_cbz(&cbz_pages, &cbz_path).expect("cbz export failed");
    assert!(cbz_size > 10_000, "CBZ too small: {cbz_size}");

    // Verify PT-BR skip semantics explicitly
    let pt_verdict = detect_language_progressive(
        "Bom dia! Você está pronto para ler este capítulo traduzido agora mesmo?",
        "pt-BR",
        Some("en"),
    );
    assert_eq!(pt_verdict.decision, LanguageDecision::SkippedSameLanguage);

    let report = serde_json::json!({
        "engine": engine.backend,
        "ortVersion": "1.20.1",
        "model": "PP-OCRv6 Mobile ONNX",
        "loadMs": (load_ms * 10.0).round() / 10.0,
        "totalRegions": total_regions,
        "cbzPath": cbz_path.to_string_lossy(),
        "cbzBytes": cbz_size,
        "ptSkipCheck": pt_verdict,
        "samples": report_items,
    });
    std::fs::write(
        out_dir.join("golden_ocr_results.json"),
        serde_json::to_string_pretty(&report).unwrap(),
    )
    .expect("write report json");

    println!("{}", serde_json::to_string_pretty(&report).unwrap());
    assert!(total_regions > 0, "Expected at least one detected text region across golden_063 samples");
}
