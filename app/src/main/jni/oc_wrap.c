#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef OC_FALLBACK_HOME
#define OC_FALLBACK_HOME "/data/user/0/com.zarmanah.opencode/files/server-home"
#endif

static int file_readable(const char *path) {
    struct stat st;
    return path && path[0] && stat(path, &st) == 0 && S_ISREG(st.st_mode);
}

static void mkdir_p(const char *path) {
    char tmp[PATH_MAX];
    size_t len = strlen(path);
    if (len == 0 || len >= sizeof(tmp)) return;
    memcpy(tmp, path, len + 1);
    for (size_t i = 1; i < len; i++) {
        if (tmp[i] == '/') {
            tmp[i] = '\0';
            mkdir(tmp, 0755);
            tmp[i] = '/';
        }
    }
    mkdir(tmp, 0755);
}

static void resolve_native_dir(char *out, size_t cap) {
    /* Direct kernel syscall avoids LD_PRELOAD interposition during JVM self-reexec. */
    long n = syscall(SYS_readlinkat, AT_FDCWD, "/proc/self/exe", out, cap - 1);
    if (n <= 0) {
        const char *env_nd = getenv("OC_NATIVE_DIR");
        if (env_nd && env_nd[0]) {
            snprintf(out, cap, "%s", env_nd);
            return;
        }
        out[0] = '\0';
        return;
    }
    out[n] = '\0';
    char *slash = strrchr(out, '/');
    if (slash) *slash = '\0';
}

static void resolve_home(const char *inv, char *out, size_t cap) {
    const char *needle = "/files/server-home";
    if (inv) {
        const char *hit = strstr(inv, needle);
        if (hit) {
            size_t len = (size_t)(hit - inv) + strlen(needle);
            if (len < cap) {
                memcpy(out, inv, len);
                out[len] = '\0';
                return;
            }
        }
    }
    const char *env_home = getenv("HOME");
    if (env_home && env_home[0]) {
        char tab[PATH_MAX];
        if (snprintf(tab, sizeof(tab), "%s/.oc-dispatch.tab", env_home) < (int)sizeof(tab) && file_readable(tab)) {
            snprintf(out, cap, "%s", env_home);
            return;
        }
    }
    snprintf(out, cap, "%s", OC_FALLBACK_HOME);
}

static int lookup_dispatch(const char *tab_path, const char *rel, const char *base,
                           char *kind, char *target, size_t target_cap,
                           char *extra, size_t extra_cap) {
    FILE *fp = fopen(tab_path, "r");
    if (!fp) return 0;

    char line[2048];
    int found = 0;
    while (fgets(line, sizeof(line), fp)) {
        size_t l = strlen(line);
        while (l > 0 && (line[l - 1] == '\n' || line[l - 1] == '\r')) line[--l] = '\0';
        if (l == 0 || line[0] == '#') continue;

        char *c1 = strchr(line, '\t');
        if (!c1) continue;
        *c1 = '\0';
        char *k = line;

        char *c2 = strchr(c1 + 1, '\t');
        if (!c2) continue;
        *c2 = '\0';
        char *kd = c1 + 1;

        char *c3 = strchr(c2 + 1, '\t');
        char *tg = c2 + 1;
        char *ex = "";
        if (c3) {
            *c3 = '\0';
            ex = c3 + 1;
        }

        if (rel && rel[0] && strcmp(k, rel) == 0) {
            *kind = kd[0];
            snprintf(target, target_cap, "%s", tg);
            snprintf(extra, extra_cap, "%s", ex);
            found = 1;
            break;
        }
        if (!found && base && strcmp(k, base) == 0) {
            *kind = kd[0];
            snprintf(target, target_cap, "%s", tg);
            snprintf(extra, extra_cap, "%s", ex);
            found = 1;
        }
    }
    fclose(fp);
    return found;
}

int main(int argc, char **argv) {
    char native_dir[PATH_MAX];
    resolve_native_dir(native_dir, sizeof(native_dir));
    if (!native_dir[0]) {
        fprintf(stderr, "oc_wrap: unable to resolve nativeLibraryDir\n");
        return 127;
    }

    const char *inv = (argc > 0 && argv && argv[0]) ? argv[0] : "";
    const char *base = strrchr(inv, '/');
    base = base ? base + 1 : inv;

    char home[PATH_MAX];
    resolve_home(inv, home, sizeof(home));

    char files_dir[PATH_MAX];
    snprintf(files_dir, sizeof(files_dir), "%s", home);
    char *s_tail = strrchr(files_dir, '/');
    if (s_tail) *s_tail = '\0';

    const char *rel = "";
    size_t hlen = strlen(home);
    if (strncmp(inv, home, hlen) == 0 && inv[hlen] == '/') {
        rel = inv + hlen + 1;
    }

    char tab_path[PATH_MAX];
    snprintf(tab_path, sizeof(tab_path), "%s/.oc-dispatch.tab", home);

    char kind = 0;
    char target[512];
    char extra[256];
    if (!lookup_dispatch(tab_path, rel, base, &kind, target, sizeof(target), extra, sizeof(extra))) {
        fprintf(stderr, "oc_wrap: unknown tool '%s' (%s)\n", base, rel);
        return 127;
    }

    setenv("HOME", home, 1);
    unsetenv("LD_PRELOAD");
    unsetenv("OC_PROC_EXE");
    unsetenv("OC_JAVA_HOME");

    char tc_usr[PATH_MAX];
    char tc_lib[PATH_MAX];
    char java_home[PATH_MAX];
    snprintf(tc_usr, sizeof(tc_usr), "%s/toolchain/usr", home);
    snprintf(tc_lib, sizeof(tc_lib), "%s/lib", tc_usr);
    snprintf(java_home, sizeof(java_home), "%s/lib/jvm/java-21-openjdk", tc_usr);

    if (kind == 'S') {
        unsetenv("LD_LIBRARY_PATH");
        char script_path[PATH_MAX];
        if (target[0] == '/') {
            snprintf(script_path, sizeof(script_path), "%s", target);
        } else {
            snprintf(script_path, sizeof(script_path), "%s/%s", home, target);
        }
        char **sh_argv = (char **)calloc((size_t)argc + 3, sizeof(char *));
        if (!sh_argv) return 127;
        sh_argv[0] = "/system/bin/sh";
        sh_argv[1] = script_path;
        for (int i = 1; i < argc; i++) sh_argv[i + 1] = argv[i];
        sh_argv[argc + 1] = NULL;
        execv("/system/bin/sh", sh_argv);
        fprintf(stderr, "oc_wrap: exec /system/bin/sh %s failed: %s\n", script_path, strerror(errno));
        return 127;
    }

    if (kind == 'M') {
        unsetenv("LD_LIBRARY_PATH");
        char server_dir[PATH_MAX];
        char musl_bin[PATH_MAX];
        char opencode_bin[PATH_MAX];
        snprintf(server_dir, sizeof(server_dir), "%s/server", files_dir);
        snprintf(musl_bin, sizeof(musl_bin), "%s/liboc_musl.so", native_dir);
        snprintf(opencode_bin, sizeof(opencode_bin), "%s/%s", native_dir, target);

        char **m_argv = (char **)calloc((size_t)argc + 5, sizeof(char *));
        if (!m_argv) return 127;
        m_argv[0] = musl_bin;
        m_argv[1] = "--library-path";
        m_argv[2] = server_dir;
        m_argv[3] = opencode_bin;
        for (int i = 1; i < argc; i++) m_argv[i + 3] = argv[i];
        m_argv[argc + 3] = NULL;
        execv(musl_bin, m_argv);
        fprintf(stderr, "oc_wrap: exec %s failed: %s\n", musl_bin, strerror(errno));
        return 127;
    }

    char elf_path[PATH_MAX];
    snprintf(elf_path, sizeof(elf_path), "%s/%s", native_dir, target);

    if (kind == 'J') {
        char ld_path[PATH_MAX * 2];
        char proc_exe[PATH_MAX];
        char preload[PATH_MAX];
        char mod_path[PATH_MAX];
        char jvm_path[PATH_MAX];
        char tc_marker[PATH_MAX];
        snprintf(mod_path, sizeof(mod_path), "%s/lib/modules", java_home);
        snprintf(jvm_path, sizeof(jvm_path), "%s/lib/server/libjvm.so", java_home);
        snprintf(tc_marker, sizeof(tc_marker), "%s/.toolchain-version", home);
        for (int wait_it = 0; wait_it < 150; wait_it++) {
            if (access(mod_path, R_OK) == 0 && access(jvm_path, R_OK) == 0 && access(tc_marker, R_OK) == 0) {
                break;
            }
            usleep(200000);
        }
        const char *tool = extra[0] ? extra : base;
        setenv("JAVA_HOME", java_home, 1);
        setenv("OC_JAVA_HOME", java_home, 1);
        snprintf(proc_exe, sizeof(proc_exe), "%s/bin/%s", java_home, tool);
        setenv("OC_PROC_EXE", proc_exe, 1);
        snprintf(ld_path, sizeof(ld_path), "%s/lib/server:%s/lib:%s/../lib:%s:%s",
                 java_home, java_home, java_home, tc_lib, native_dir);
        setenv("LD_LIBRARY_PATH", ld_path, 1);
        snprintf(preload, sizeof(preload), "%s/liboc_preload.so", native_dir);
        setenv("LD_PRELOAD", preload, 1);
        execv(elf_path, argv);
        fprintf(stderr, "oc_wrap: exec %s failed: %s\n", elf_path, strerror(errno));
        return 127;
    }

    if (strcmp(extra, "adb") == 0) {
        char and_home[PATH_MAX];
        char tmp_dir[PATH_MAX];
        char adb_libs[PATH_MAX];
        snprintf(and_home, sizeof(and_home), "%s/.android", home);
        snprintf(tmp_dir, sizeof(tmp_dir), "%s/tmp", home);
        snprintf(adb_libs, sizeof(adb_libs), "%s/lib/adb-libs", tc_usr);
        mkdir_p(and_home);
        mkdir_p(tmp_dir);
        setenv("ANDROID_USER_HOME", and_home, 1);
        setenv("TMPDIR", tmp_dir, 1);
        setenv("ANDROID_ADB_SERVER_PORT", "15037", 0);
        setenv("LD_LIBRARY_PATH", adb_libs, 1);
    } else if (strcmp(extra, "git") == 0) {
        char exec_path[PATH_MAX];
        char tls1[PATH_MAX];
        char tls2[PATH_MAX];
        snprintf(exec_path, sizeof(exec_path), "%s/libexec/git-core", tc_usr);
        setenv("LD_LIBRARY_PATH", tc_lib, 1);
        setenv("GIT_EXEC_PATH", exec_path, 1);
        snprintf(tls1, sizeof(tls1), "%s/etc/tls/cert.pem", tc_usr);
        snprintf(tls2, sizeof(tls2), "%s/server/ca-certificates.crt", files_dir);
        if (file_readable(tls1)) {
            setenv("SSL_CERT_FILE", tls1, 0);
            setenv("GIT_SSL_CAINFO", tls1, 0);
        } else if (file_readable(tls2)) {
            setenv("SSL_CERT_FILE", tls2, 0);
            setenv("GIT_SSL_CAINFO", tls2, 0);
        }
    } else if (strcmp(extra, "uclib") == 0) {
        setenv("LD_LIBRARY_PATH", tc_lib, 1);
    } else {
        unsetenv("LD_LIBRARY_PATH");
    }

    execv(elf_path, argv);
    fprintf(stderr, "oc_wrap: exec %s failed: %s\n", elf_path, strerror(errno));
    return 127;
}
