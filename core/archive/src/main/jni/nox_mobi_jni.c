/**
 * Safe C helper + JNI bridge around clean libmobi v0.12 (NO USE_ENCRYPTION / NO DRM bypass).
 * Compiles both as Android JNI (`libnoxmobi.so` across 4 ABIs) and host JVM test library (`libnoxmobi_host.so`).
 */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <sys/stat.h>

#include "mobi.h"
#include "index.h"

#define NOX_MAX_INPUT_BYTES (200ULL * 1024ULL * 1024ULL)
#define NOX_MAX_RESOURCE_BYTES (32ULL * 1024ULL * 1024ULL)
#define NOX_MAX_TOTAL_BYTES (150ULL * 1024ULL * 1024ULL)
#define NOX_MAX_PARTS 2000

static void json_write_escaped(FILE *fp, const char *s) {
    fputc('"', fp);
    if (s) {
        for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
            unsigned char c = *p;
            if (c == '"') fputs("\\\"", fp);
            else if (c == '\\') fputs("\\\\", fp);
            else if (c == '\b') fputs("\\b", fp);
            else if (c == '\f') fputs("\\f", fp);
            else if (c == '\n') fputs("\\n", fp);
            else if (c == '\r') fputs("\\r", fp);
            else if (c == '\t') fputs("\\t", fp);
            else if (c < 0x20) fprintf(fp, "\\u%04x", (unsigned)c);
            else fputc(c, fp);
        }
    }
    fputc('"', fp);
}

static const char *filetype_ext(MOBIFiletype t) {
    switch (t) {
        case T_JPG: return "jpg";
        case T_GIF: return "gif";
        case T_PNG: return "png";
        case T_BMP: return "bmp";
        case T_SVG: return "svg";
        case T_CSS: return "css";
        case T_HTML: return "html";
        default: return NULL;
    }
}

static int write_bytes_file(const char *path, const unsigned char *data, size_t size) {
    FILE *fp = fopen(path, "wb");
    if (!fp) return -1;
    if (size > 0 && fwrite(data, 1, size, fp) != size) {
        fclose(fp);
        return -1;
    }
    fclose(fp);
    return 0;
}

static void free_meta_str(char *s) {
    if (s) free(s);
}

static int unpack_mobi_impl(const char *input_path, const char *output_dir) {
    if (!input_path || !output_dir || !*input_path || !*output_dir) return -1;

    struct stat st;
    if (stat(input_path, &st) != 0 || st.st_size <= 0) return -3;
    if ((unsigned long long)st.st_size > NOX_MAX_INPUT_BYTES) return -4;

    MOBIData *m = mobi_init();
    if (!m) return -5;

    MOBI_RET ret = mobi_load_filename(m, input_path);
    if (ret == MOBI_FILE_ENCRYPTED) {
        mobi_free(m);
        return -2;
    }
    if (ret != MOBI_SUCCESS) {
        mobi_free(m);
        return -3;
    }
    if (mobi_is_encrypted(m)) {
        mobi_free(m);
        return -2;
    }

    MOBIRawml *rawml = mobi_init_rawml(m);
    if (!rawml) {
        mobi_free(m);
        return -5;
    }
    ret = mobi_parse_rawml(rawml, m);
    if (ret == MOBI_FILE_ENCRYPTED) {
        mobi_free_rawml(rawml);
        mobi_free(m);
        return -2;
    }
    if (ret != MOBI_SUCCESS) {
        mobi_free_rawml(rawml);
        mobi_free(m);
        return -3;
    }

    unsigned long long total_written = 0;
    char pathbuf[2048];
    int is_kf8 = mobi_is_rawml_kf8(rawml) ? 1 : 0;

    // Extract resources (images/svg/css) keeping original quality intact.
    int res_count = 0;
    size_t first_img_idx = 0;
    int cover_found = 0;
    uint32_t exth_cover = MOBI_NOTSET;
    MOBIExthHeader *eh_cover = mobi_get_exthrecord_by_tag(m, EXTH_COVEROFFSET);
    if (eh_cover && eh_cover->data && eh_cover->size >= 4) {
        exth_cover = mobi_decode_exthvalue((const unsigned char *)eh_cover->data, eh_cover->size);
    }

    // Also try extracting cover directly from PDB image records if EXTH_COVEROFFSET is set.
    char cover_filename[128] = {0};
    if (exth_cover != MOBI_NOTSET && m->mh && m->mh->image_index && *m->mh->image_index != MOBI_NOTSET) {
        size_t cover_rec_num = (size_t)(*m->mh->image_index) + (size_t)exth_cover;
        MOBIPdbRecord *rec = mobi_get_record_by_seqnumber(m, cover_rec_num);
        if (rec && rec->data && rec->size > 8 && rec->size <= NOX_MAX_RESOURCE_BYTES) {
            const char *cext = "jpg";
            if (rec->size >= 8 && rec->data[0] == 0x89 && rec->data[1] == 'P' && rec->data[2] == 'N' && rec->data[3] == 'G') cext = "png";
            else if (rec->size >= 3 && rec->data[0] == 'G' && rec->data[1] == 'I' && rec->data[2] == 'F') cext = "gif";
            else if (rec->size >= 2 && rec->data[0] == 'B' && rec->data[1] == 'M') cext = "bmp";
            snprintf(cover_filename, sizeof(cover_filename), "cover.%s", cext);
            snprintf(pathbuf, sizeof(pathbuf), "%s/%s", output_dir, cover_filename);
            if (write_bytes_file(pathbuf, rec->data, rec->size) == 0) {
                total_written += rec->size;
                cover_found = 1;
            } else {
                cover_filename[0] = '\0';
            }
        }
    }

    snprintf(pathbuf, sizeof(pathbuf), "%s/resources.json", output_dir);
    FILE *res_fp = fopen(pathbuf, "wb");
    if (res_fp) fputc('[', res_fp);
    int first_res_json = 1;

    for (MOBIPart *part = rawml->resources; part != NULL; part = part->next) {
        if (!part->data || part->size == 0) continue;
        if (part->size > NOX_MAX_RESOURCE_BYTES) continue;
        const char *ext = filetype_ext(part->type);
        if (!ext) continue;
        if (total_written + part->size > NOX_MAX_TOTAL_BYTES) break;
        char fname[128];
        snprintf(fname, sizeof(fname), "res_%04zu.%s", part->uid, ext);
        snprintf(pathbuf, sizeof(pathbuf), "%s/%s", output_dir, fname);
        if (write_bytes_file(pathbuf, part->data, part->size) == 0) {
            total_written += part->size;
            res_count++;
            if (res_fp) {
                if (!first_res_json) fputc(',', res_fp);
                first_res_json = 0;
                fprintf(res_fp, "{\"uid\":%zu,\"file\":\"%s\",\"type\":%d}", part->uid, fname, (int)part->type);
            }
            if (!cover_found && (part->type == T_JPG || part->type == T_PNG || part->type == T_GIF || part->type == T_BMP)) {
                snprintf(cover_filename, sizeof(cover_filename), "cover.%s", ext);
                snprintf(pathbuf, sizeof(pathbuf), "%s/%s", output_dir, cover_filename);
                if (write_bytes_file(pathbuf, part->data, part->size) == 0) {
                    cover_found = 1;
                    first_img_idx = part->uid;
                }
            }
        }
    }
    if (res_fp) { fputc(']', res_fp); fclose(res_fp); }
    (void)first_img_idx;

    // Extract markup parts (KF8) or main flow HTML (MOBI/AZW/PalmDOC).
    int part_count = 0;
    snprintf(pathbuf, sizeof(pathbuf), "%s/parts.json", output_dir);
    FILE *parts_fp = fopen(pathbuf, "wb");
    if (parts_fp) fputc('[', parts_fp);
    int first_part_json = 1;

    MOBIPart *head = (is_kf8 && rawml->markup) ? rawml->markup : (rawml->flow ? rawml->flow : rawml->markup);
    for (MOBIPart *part = head; part != NULL && part_count < NOX_MAX_PARTS; part = part->next) {
        if (!part->data || part->size == 0) continue;
        if (is_kf8 && rawml->markup && part->type != T_HTML && part->type != T_SVG) continue;
        if (!is_kf8 && rawml->flow && part->type != T_HTML && part_count > 0) continue;
        if (total_written + part->size > NOX_MAX_TOTAL_BYTES) break;
        char fname[128];
        snprintf(fname, sizeof(fname), "part_%04d.html", part_count);
        snprintf(pathbuf, sizeof(pathbuf), "%s/%s", output_dir, fname);
        if (write_bytes_file(pathbuf, part->data, part->size) == 0) {
            total_written += part->size;
            if (parts_fp) {
                if (!first_part_json) fputc(',', parts_fp);
                first_part_json = 0;
                fprintf(parts_fp, "{\"index\":%d,\"uid\":%zu,\"file\":\"%s\"}", part_count, part->uid, fname);
            }
            part_count++;
        }
    }
    if (parts_fp) { fputc(']', parts_fp); fclose(parts_fp); }

    // Write NCX entries (label, filepos, part_idx, parent_idx) for TOC & chapter splitting.
    snprintf(pathbuf, sizeof(pathbuf), "%s/ncx.json", output_dir);
    FILE *ncx_fp = fopen(pathbuf, "wb");
    if (ncx_fp) {
        fputc('[', ncx_fp);
        int first_ncx = 1;
        if (rawml->ncx && rawml->ncx->entries) {
            for (size_t i = 0; i < rawml->ncx->entries_count && i < NOX_MAX_PARTS; i++) {
                MOBIIndexEntry e = rawml->ncx->entries[i];
                char *label = NULL;
                uint32_t filepos = MOBI_NOTSET;
                uint32_t level = 0;
                uint32_t fid = MOBI_NOTSET;
                for (size_t j = 0; j < e.tags_count; j++) {
                    MOBIIndexTag t = e.tags[j];
                    if (t.tagid == 1 && t.tagvalues_count > 0) filepos = t.tagvalues[0];
                    else if (t.tagid == 3 && t.tagvalues_count >= 2 && rawml->ncx->cncx_record) {
                        free_meta_str(label);
                        label = mobi_get_cncx_string_flat(rawml->ncx->cncx_record, t.tagvalues[0], t.tagvalues[1]);
                    } else if (t.tagid == 4 && t.tagvalues_count > 0) {
                        level = t.tagvalues[0];
                    } else if (t.tagid == 6 && t.tagvalues_count > 0) {
                        fid = t.tagvalues[0];
                    }
                }
                if (!label && e.label && e.label[0]) {
                    label = strdup(e.label);
                }
                if (!first_ncx) fputc(',', ncx_fp);
                first_ncx = 0;
                fputs("{\"label\":", ncx_fp);
                json_write_escaped(ncx_fp, label ? label : "");
                fprintf(ncx_fp, ",\"filepos\":%u,\"level\":%u,\"fid\":%u}", filepos, level, fid);
                free_meta_str(label);
            }
        }
        fputc(']', ncx_fp);
        fclose(ncx_fp);
    }

    // Write metadata JSON.
    char *title = mobi_meta_get_title(m);
    char *author = mobi_meta_get_author(m);
    char *desc = mobi_meta_get_description(m);
    char *lang = mobi_meta_get_language(m);
    char *pub = mobi_meta_get_publisher(m);
    char *subj = mobi_meta_get_subject(m);

    snprintf(pathbuf, sizeof(pathbuf), "%s/meta.json", output_dir);
    FILE *meta_fp = fopen(pathbuf, "wb");
    if (meta_fp) {
        fputs("{\"title\":", meta_fp);
        json_write_escaped(meta_fp, title ? title : "");
        fputs(",\"author\":", meta_fp);
        json_write_escaped(meta_fp, author ? author : "");
        fputs(",\"description\":", meta_fp);
        json_write_escaped(meta_fp, desc ? desc : "");
        fputs(",\"language\":", meta_fp);
        json_write_escaped(meta_fp, lang ? lang : "");
        fputs(",\"publisher\":", meta_fp);
        json_write_escaped(meta_fp, pub ? pub : "");
        fputs(",\"subject\":", meta_fp);
        json_write_escaped(meta_fp, subj ? subj : "");
        fputs(",\"coverFile\":", meta_fp);
        json_write_escaped(meta_fp, cover_filename);
        fprintf(meta_fp, ",\"isKf8\":%s,\"partCount\":%d,\"resourceCount\":%d,\"fileVersion\":%zu}",
                is_kf8 ? "true" : "false", part_count, res_count, mobi_get_fileversion(m));
        fclose(meta_fp);
    }

    free_meta_str(title);
    free_meta_str(author);
    free_meta_str(desc);
    free_meta_str(lang);
    free_meta_str(pub);
    free_meta_str(subj);

    mobi_free_rawml(rawml);
    mobi_free(m);
    return (part_count > 0) ? 0 : -6;
}

JNIEXPORT jint JNICALL
Java_mihon_core_archive_MobiEpubConverter_nativeUnpackMobi(
    JNIEnv *env,
    jclass clazz,
    jstring jInputPath,
    jstring jOutputDir
) {
    (void)clazz;
    if (!jInputPath || !jOutputDir) return -1;
    const char *in_path = (*env)->GetStringUTFChars(env, jInputPath, NULL);
    const char *out_dir = (*env)->GetStringUTFChars(env, jOutputDir, NULL);
    int rc = -1;
    if (in_path && out_dir) {
        rc = unpack_mobi_impl(in_path, out_dir);
    }
    if (in_path) (*env)->ReleaseStringUTFChars(env, jInputPath, in_path);
    if (out_dir) (*env)->ReleaseStringUTFChars(env, jOutputDir, out_dir);
    return (jint)rc;
}
