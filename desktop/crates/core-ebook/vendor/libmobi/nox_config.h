/**
 * Portable configuration header for vendored libmobi v0.12 (Project Nox AD7-01).
 * Intentionally excludes USE_ENCRYPTION (zero DRM removal/decryption code compiled).
 */
#ifndef NOX_LIBMOBI_CONFIG_H
#define NOX_LIBMOBI_CONFIG_H

#define PACKAGE_NAME "libmobi"
#define PACKAGE_VERSION "0.12"
#define USE_MINIZ 1
#define USE_XMLWRITER 1

#define HAVE_STDINT_H 1
#define HAVE_STDBOOL_H 1
#define HAVE_SYS_STAT_H 1
#define HAVE_INTTYPES_H 1

#ifndef _WIN32
#define HAVE_UNISTD_H 1
#define HAVE_STRINGS_H 1
#endif

#if defined(_MSC_VER)
#ifndef _CRT_SECURE_NO_WARNINGS
#define _CRT_SECURE_NO_WARNINGS 1
#endif
#ifndef _CRT_NONSTDC_NO_DEPRECATE
#define _CRT_NONSTDC_NO_DEPRECATE 1
#endif
#define __attribute__(x)
#endif

#endif /* NOX_LIBMOBI_CONFIG_H */
