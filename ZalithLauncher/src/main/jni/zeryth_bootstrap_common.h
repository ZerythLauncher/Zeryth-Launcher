/*
 * Zeryth on-demand Rust engine bootstrap.
 *
 * The APK only carries this tiny NativeActivity shim. The real Starling/Horizon
 * engine libraries are downloaded into filesDir/engine-packs/<engine>/packs/<sha>/
 * on first use. Java preloads the downloaded closure before super.onCreate (so
 * System.load has registered the real libraries on the app classloader); this
 * shim resolves the current pack, dlopens its libraries globally and forwards
 * ANativeActivity_onCreate to the real entry point.
 */
#ifndef ZERYTH_BOOTSTRAP_COMMON_H
#define ZERYTH_BOOTSTRAP_COMMON_H

#include <android/log.h>
#include <android/native_activity.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define ZERYTH_LOG_TAG "ZerythBootstrap"
#define ZERYTH_LOGI(...) __android_log_print(ANDROID_LOG_INFO, ZERYTH_LOG_TAG, __VA_ARGS__)
#define ZERYTH_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, ZERYTH_LOG_TAG, __VA_ARGS__)

static int zeryth_file_exists(const char *path) {
    struct stat st;
    return path != NULL && stat(path, &st) == 0 && S_ISREG(st.st_mode);
}

static int zeryth_valid_name(const char *name) {
    if (name == NULL || name[0] == '\0' || name[0] == '.') return 0;
    if (strlen(name) > 160) return 0;
    for (const char *p = name; *p != '\0'; p++) {
        if (*p == '/' || *p == '\\' || *p == '\n' || *p == '\r') return 0;
    }
    return 1;
}

/* filesDir/engine-packs/<engine>/current exists? */
static int zeryth_current_exists(const char *root) {
    char path[2048];
    int written = snprintf(path, sizeof(path), "%s/engine-packs/%s/current",
                           root, ZERYTH_ENGINE);
    return written > 0 && (size_t)written < sizeof(path) && zeryth_file_exists(path);
}

static int zeryth_find_files_dir(ANativeActivity *activity, char *out, size_t cap) {
    if (activity != NULL && activity->internalDataPath != NULL && activity->internalDataPath[0] != '\0') {
        const char *root = activity->internalDataPath;
        if (zeryth_current_exists(root)) {
            snprintf(out, cap, "%s", root);
            return 1;
        }
        /* Some platform versions report the app data dir instead of files/. */
        char candidate[2048];
        int written = snprintf(candidate, sizeof(candidate), "%s/files", root);
        if (written > 0 && (size_t)written < sizeof(candidate) && zeryth_current_exists(candidate)) {
            snprintf(out, cap, "%s", candidate);
            return 1;
        }
        /* Even when nothing is downloaded yet, report filesDir for the error path. */
        if (written > 0 && (size_t)written < sizeof(candidate)) {
            struct stat st;
            if (stat(candidate, &st) == 0 && S_ISDIR(st.st_mode)) {
                snprintf(out, cap, "%s", candidate);
                return 1;
            }
        }
        snprintf(out, cap, "%s", root);
        return 1;
    }
    /* JNI fallback: activity->clazz is the NativeActivity instance and env is valid on the main thread. */
    if (activity != NULL && activity->env != NULL && activity->clazz != NULL) {
        JNIEnv *env = activity->env;
        jclass cls = (*env)->GetObjectClass(env, activity->clazz);
        if (cls != NULL) {
            jmethodID get_files_dir = (*env)->GetMethodID(env, cls, "getFilesDir", "()Ljava/io/File;");
            if (get_files_dir != NULL) {
                jobject file = (*env)->CallObjectMethod(env, activity->clazz, get_files_dir);
                if (file != NULL) {
                    jclass file_cls = (*env)->GetObjectClass(env, file);
                    jmethodID get_path = (*env)->GetMethodID(env, file_cls, "getAbsolutePath", "()Ljava/lang/String;");
                    if (get_path != NULL) {
                        jstring path = (jstring)(*env)->CallObjectMethod(env, file, get_path);
                        if (path != NULL) {
                            const char *utf = (*env)->GetStringUTFChars(env, path, NULL);
                            if (utf != NULL) {
                                snprintf(out, cap, "%s", utf);
                                (*env)->ReleaseStringUTFChars(env, path, utf);
                                (*env)->DeleteLocalRef(env, path);
                                (*env)->DeleteLocalRef(env, file_cls);
                                (*env)->DeleteLocalRef(env, file);
                                (*env)->DeleteLocalRef(env, cls);
                                return 1;
                            }
                        }
                    }
                    (*env)->DeleteLocalRef(env, file_cls);
                    (*env)->DeleteLocalRef(env, file);
                }
            }
            (*env)->DeleteLocalRef(env, cls);
        }
    }
    return 0;
}

static int zeryth_resolve_pack_dir(ANativeActivity *activity, char *out, size_t cap) {
    char files_dir[2048];
    if (!zeryth_find_files_dir(activity, files_dir, sizeof(files_dir))) {
        ZERYTH_LOGE("cannot resolve filesDir for %s", ZERYTH_ENGINE);
        return 0;
    }
    char current_path[2048];
    int written = snprintf(current_path, sizeof(current_path), "%s/engine-packs/%s/current",
                           files_dir, ZERYTH_ENGINE);
    if (written <= 0 || (size_t)written >= sizeof(current_path)) return 0;
    FILE *file = fopen(current_path, "r");
    if (file == NULL) {
        ZERYTH_LOGE("%s engine not downloaded (%s missing)", ZERYTH_ENGINE, current_path);
        return 0;
    }
    char pack[160];
    if (fgets(pack, sizeof(pack), file) == NULL) pack[0] = '\0';
    fclose(file);
    size_t length = strlen(pack);
    while (length > 0 && (pack[length - 1] == '\n' || pack[length - 1] == '\r' ||
                          pack[length - 1] == ' ' || pack[length - 1] == '\t')) {
        pack[--length] = '\0';
    }
    if (!zeryth_valid_name(pack)) {
        ZERYTH_LOGE("invalid current pack name for %s: '%s'", ZERYTH_ENGINE, pack);
        return 0;
    }
    written = snprintf(out, cap, "%s/engine-packs/%s/packs/%s", files_dir, ZERYTH_ENGINE, pack);
    return written > 0 && (size_t)written < cap;
}

/*
 * The engine libraries carry DT_RUNPATH=$ORIGIN, so dlopen() of the entry
 * library resolves the whole closure from this pack directory in one linker
 * group. Java System.load() normally already loaded it on the app classloader;
 * this dlopen returns the same handle (or loads the group as a fallback).
 */
static void *zeryth_open_entry(const char *pack_dir, char *entry_path, size_t entry_cap) {
    int written = snprintf(entry_path, entry_cap, "%s/%s", pack_dir, ZERYTH_ENTRY_LIBRARY);
    if (written <= 0 || (size_t)written >= entry_cap) {
        ZERYTH_LOGE("%s entry path too long", ZERYTH_ENGINE);
        return NULL;
    }
    void *entry = dlopen(entry_path, RTLD_NOW | RTLD_GLOBAL);
    if (entry == NULL) {
        ZERYTH_LOGE("dlopen entry %s failed: %s", entry_path, dlerror());
        return NULL;
    }
    return entry;
}

__attribute__((visibility("default")))
void ZERYTH_BOOTSTRAP_NAME(ANativeActivity *activity, void *saved_state, size_t saved_state_size) {
    char pack_dir[2048];
    if (!zeryth_resolve_pack_dir(activity, pack_dir, sizeof(pack_dir))) {
        return;
    }
    ZERYTH_LOGI("%s engine bootstrap: %s", ZERYTH_ENGINE, pack_dir);
    char entry_path[2048];
    void *entry = zeryth_open_entry(pack_dir, entry_path, sizeof(entry_path));
    if (entry == NULL) {
        return;
    }
    typedef void (*zeryth_on_create)(ANativeActivity *, void *, size_t);
    zeryth_on_create on_create = (zeryth_on_create)dlsym(entry, ZERYTH_ENTRY_SYMBOL);
    if (on_create == NULL) {
        on_create = (zeryth_on_create)dlsym(RTLD_DEFAULT, ZERYTH_ENTRY_SYMBOL);
    }
    if (on_create == NULL) {
        ZERYTH_LOGE("%s entry symbol %s missing: %s", ZERYTH_ENGINE, ZERYTH_ENTRY_SYMBOL, dlerror());
        return;
    }
    ZERYTH_LOGI("%s engine bootstrap: calling %s", ZERYTH_ENGINE, ZERYTH_ENTRY_SYMBOL);
    on_create(activity, saved_state, saved_state_size);
}

#endif
