#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <limits.h>
#include <pthread.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/*
 * OpenJDK helper preloaded via LD_PRELOAD so executables invoked from read-only
 * nativeLibraryDir resolve $JAVA_HOME/lib/{jvm.cfg,modules,server/libjvm.so} cleanly.
 */

static char g_fake_jli[1024];
static char g_fake_jvm[1024];
static char g_fake_java[1024];
static char g_fake_awt[1024];
static pthread_mutex_t g_dl_mu = PTHREAD_MUTEX_INITIALIZER;

static int is_proc_self_exe(const char *pathname) {
    if (!pathname) return 0;
    if (strcmp(pathname, "/proc/self/exe") == 0) return 1;
    char pid_exe[64];
    snprintf(pid_exe, sizeof(pid_exe), "/proc/%d/exe", (int)getpid());
    return strcmp(pathname, pid_exe) == 0;
}

static ssize_t handle_proc_exe(const char *pathname, char *buf, size_t bufsiz) {
    if (!buf || bufsiz == 0 || !is_proc_self_exe(pathname)) return -1;
    const char *exe = getenv("OC_PROC_EXE");
    if (!exe || !exe[0]) return -1;
    size_t len = strlen(exe);
    size_t n = len < bufsiz ? len : bufsiz;
    memcpy(buf, exe, n);
    return (ssize_t)n;
}

static int normalize_abs_path(const char *in, char *out, size_t cap) {
    if (!in || in[0] != '/' || cap < 2) return 0;
    char work[PATH_MAX];
    size_t in_len = strlen(in);
    if (in_len >= sizeof(work)) return 0;
    memcpy(work, in, in_len + 1);

    const char *segs[256];
    int nseg = 0;
    char *p = work;
    while (*p) {
        while (*p == '/') p++;
        if (!*p) break;
        char *start = p;
        while (*p && *p != '/') p++;
        if (*p) *p++ = '\0';
        if (strcmp(start, ".") == 0) continue;
        if (strcmp(start, "..") == 0) {
            if (nseg > 0) nseg--;
            continue;
        }
        if (nseg >= 256) return 0;
        segs[nseg++] = start;
    }

    size_t pos = 0;
    if (nseg == 0) {
        out[pos++] = '/';
        out[pos] = '\0';
        return 1;
    }
    for (int i = 0; i < nseg; i++) {
        size_t sl = strlen(segs[i]);
        if (pos + 1 + sl >= cap) return 0;
        out[pos++] = '/';
        memcpy(out + pos, segs[i], sl);
        pos += sl;
    }
    out[pos] = '\0';
    return 1;
}

static const char *set_fake_path(char *dst, size_t cap, const char *jh, const char *suffix) {
    size_t jlen = strlen(jh);
    size_t slen = strlen(suffix);
    if (jlen + slen >= cap) return NULL;
    memcpy(dst, jh, jlen);
    memcpy(dst + jlen, suffix, slen + 1);
    return dst;
}

ssize_t readlink(const char *pathname, char *buf, size_t bufsiz) {
    ssize_t r = handle_proc_exe(pathname, buf, bufsiz);
    if (r >= 0) return r;
    typedef ssize_t (*fn_t)(const char *, char *, size_t);
    static fn_t real_fn = NULL;
    if (!real_fn) real_fn = (fn_t)dlsym(RTLD_NEXT, "readlink");
    return real_fn ? real_fn(pathname, buf, bufsiz) : -1;
}

ssize_t readlinkat(int dirfd, const char *pathname, char *buf, size_t bufsiz) {
    ssize_t r = handle_proc_exe(pathname, buf, bufsiz);
    if (r >= 0) return r;
    typedef ssize_t (*fn_t)(int, const char *, char *, size_t);
    static fn_t real_fn = NULL;
    if (!real_fn) real_fn = (fn_t)dlsym(RTLD_NEXT, "readlinkat");
    return real_fn ? real_fn(dirfd, pathname, buf, bufsiz) : -1;
}

ssize_t __readlink_chk(const char *pathname, char *buf, size_t bufsiz, size_t bos) {
    if (bufsiz > bos) abort();
    ssize_t r = handle_proc_exe(pathname, buf, bufsiz);
    if (r >= 0) return r;
    typedef ssize_t (*fn_t)(const char *, char *, size_t, size_t);
    static fn_t real_fn = NULL;
    if (!real_fn) real_fn = (fn_t)dlsym(RTLD_NEXT, "__readlink_chk");
    return real_fn ? real_fn(pathname, buf, bufsiz, bos) : readlink(pathname, buf, bufsiz);
}

ssize_t __readlinkat_chk(int dirfd, const char *pathname, char *buf, size_t bufsiz, size_t bos) {
    if (bufsiz > bos) abort();
    ssize_t r = handle_proc_exe(pathname, buf, bufsiz);
    if (r >= 0) return r;
    typedef ssize_t (*fn_t)(int, const char *, char *, size_t, size_t);
    static fn_t real_fn = NULL;
    if (!real_fn) real_fn = (fn_t)dlsym(RTLD_NEXT, "__readlinkat_chk");
    return real_fn ? real_fn(dirfd, pathname, buf, bufsiz, bos) : readlinkat(dirfd, pathname, buf, bufsiz);
}

char *realpath(const char *path, char *resolved_path) {
    typedef char *(*fn_t)(const char *, char *);
    static fn_t real_fn = NULL;
    if (!real_fn) real_fn = (fn_t)dlsym(RTLD_NEXT, "realpath");
    if (!real_fn) {
        errno = ENOSYS;
        return NULL;
    }

    char realbuf[PATH_MAX];
    char *r = real_fn(path, realbuf);
    if (!r) return NULL;

    const char *jh = getenv("OC_JAVA_HOME");
    if (jh && jh[0] && path &&
        (strstr(realbuf, "/libtc_") != NULL || strstr(realbuf, "/liboc_") != NULL)) {
        char norm[PATH_MAX];
        if (normalize_abs_path(path, norm, sizeof(norm))) {
            size_t jlen = strlen(jh);
            if (strncmp(norm, jh, jlen) == 0 && (norm[jlen] == '/' || norm[jlen] == '\0')) {
                if (resolved_path) {
                    memcpy(resolved_path, norm, strlen(norm) + 1);
                    return resolved_path;
                }
                return strdup(norm);
            }
        }
    }

    if (resolved_path) {
        memcpy(resolved_path, realbuf, strlen(realbuf) + 1);
        return resolved_path;
    }
    return strdup(realbuf);
}

int dladdr(const void *addr, Dl_info *info) {
    typedef int (*fn_t)(const void *, Dl_info *);
    static fn_t real_fn = NULL;
    if (!real_fn) real_fn = (fn_t)dlsym(RTLD_NEXT, "dladdr");
    if (!real_fn) return 0;
    int rc = real_fn(addr, info);
    if (rc != 0 && info && info->dli_fname) {
        const char *jh = getenv("OC_JAVA_HOME");
        if (jh && jh[0]) {
            const char *fn = info->dli_fname;
            const char *rep = NULL;
            pthread_mutex_lock(&g_dl_mu);
            if (strstr(fn, "jli") != NULL) {
                rep = set_fake_path(g_fake_jli, sizeof(g_fake_jli), jh, "/lib/libjli.so");
            } else if (strstr(fn, "libjvm") != NULL) {
                rep = set_fake_path(g_fake_jvm, sizeof(g_fake_jvm), jh, "/lib/server/libjvm.so");
            } else if (strstr(fn, "libjava.so") != NULL || strstr(fn, "libjava_so") != NULL) {
                rep = set_fake_path(g_fake_java, sizeof(g_fake_java), jh, "/lib/libjava.so");
            } else if (strstr(fn, "libawt.so") != NULL || strstr(fn, "libawt_so") != NULL) {
                rep = set_fake_path(g_fake_awt, sizeof(g_fake_awt), jh, "/lib/libawt.so");
            }
            if (rep) info->dli_fname = rep;
            pthread_mutex_unlock(&g_dl_mu);
        }
    }
    return rc;
}
