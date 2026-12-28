fn main() {
    let vendor = std::path::PathBuf::from("vendor/libmobi");
    let target_env = std::env::var("CARGO_CFG_TARGET_ENV").unwrap_or_default();
    let is_msvc = target_env == "msvc";

    // Build miniz separately with libmobi's required isolated flags.
    let mut miniz = cc::Build::new();
    miniz
        .file(vendor.join("miniz.c"))
        .include(&vendor)
        .define("MINIZ_NO_STDIO", None)
        .define("MINIZ_NO_ZLIB_COMPATIBLE_NAMES", None)
        .define("MINIZ_NO_TIME", None)
        .define("MINIZ_NO_ARCHIVE_APIS", None)
        .define("MINIZ_NO_ARCHIVE_WRITING_APIS", None)
        .warnings(false);
    if is_msvc {
        miniz.define("_CRT_SECURE_NO_WARNINGS", None);
        miniz.flag_if_supported("/wd4244");
        miniz.flag_if_supported("/wd4267");
        miniz.flag_if_supported("/wd4996");
        miniz.flag_if_supported("/wd4146");
    } else {
        miniz.flag_if_supported("-std=gnu99");
        miniz.flag_if_supported("-fvisibility=hidden");
    }
    miniz.compile("nox_miniz");

    // Compile clean libmobi v0.12 WITHOUT encryption.c (zero DRM bypass code).
    let sources = [
        "buffer.c",
        "compression.c",
        "debug.c",
        "index.c",
        "memory.c",
        "meta.c",
        "opf.c",
        "parse_rawml.c",
        "read.c",
        "structure.c",
        "util.c",
        "write.c",
        "xmlwriter.c",
    ];
    let mut lib = cc::Build::new();
    for s in &sources {
        lib.file(vendor.join(s));
    }
    lib.include(&vendor)
        .define("USE_MINIZ", "1")
        .define("USE_XMLWRITER", "1")
        .define("PACKAGE_VERSION", "\"0.12\"")
        .warnings(false);
    if is_msvc {
        lib.define("_CRT_SECURE_NO_WARNINGS", None);
        lib.define("_CRT_NONSTDC_NO_DEPRECATE", None);
        lib.flag_if_supported("/wd4244");
        lib.flag_if_supported("/wd4267");
        lib.flag_if_supported("/wd4996");
        lib.flag_if_supported("/wd4101");
        lib.flag_if_supported("/wd4018");
    } else {
        lib.flag_if_supported("-std=gnu99");
        lib.flag_if_supported("-fvisibility=hidden");
    }
    lib.compile("nox_libmobi");

    println!("cargo:rerun-if-changed=vendor/libmobi");
    println!("cargo:rerun-if-changed=build.rs");
}
