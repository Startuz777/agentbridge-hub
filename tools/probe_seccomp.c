#define _GNU_SOURCE
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include <unistd.h>
#include <signal.h>
#include <sys/wait.h>
#include <sys/ptrace.h>
#include <sys/xattr.h>

static void self_dir(char *out, size_t n) {
    ssize_t k = readlink("/proc/self/exe", out, n - 1);
    if (k <= 0) { out[0] = 0; return; }
    out[k] = 0;
    char *s = strrchr(out, '/');
    if (s) *s = 0;
}

static void try_exec(const char *path, const char *arg) {
    pid_t p = fork();
    if (p == 0) {
        execl(path, path, arg, (char *)0);
        printf("  exec %s: errno=%d (%s)\n", path, errno, strerror(errno));
        _exit(111);
    }
    int st = 0;
    waitpid(p, &st, 0);
    if (WIFEXITED(st)) printf("  exec %s: exit=%d\n", path, WEXITSTATUS(st));
    else if (WIFSIGNALED(st)) printf("  exec %s: signal %d\n", path, WTERMSIG(st));
}

int main(void) {
    setvbuf(stdout, NULL, _IONBF, 0);
    printf("probe3 start\n");

    FILE *f = fopen("/proc/self/status", "r");
    char l[256];
    while (f && fgets(l, sizeof l, f)) {
        if (!strncmp(l, "Seccomp", 7)) printf("%s", l);
    }
    if (f) fclose(f);

    const char *bb = "/data/user/0/com.ridmark.agentbridgehub/files/alpine/rootfs/bin/busybox";
    char lab[256];
    ssize_t n = getxattr(bb, "security.selinux", lab, sizeof lab - 1);
    if (n > 0) { lab[n] = 0; printf("label busybox: %s\n", lab); }
    else printf("label busybox: errno=%d (%s)\n", errno, strerror(errno));

    try_exec(bb, "true");

    char dir[512], proot[600];
    self_dir(dir, sizeof dir);
    snprintf(proot, sizeof proot, "%s/libproot.so", dir);
    printf("proot=%s\n", proot);

    pid_t p = fork();
    if (p == 0) {
        errno = 0;
        if (ptrace(PTRACE_TRACEME, 0, 0, 0)) printf("  traceme errno=%d\n", errno);
        execl(proot, proot, "-V", (char *)0);
        printf("  exec proot errno=%d (%s)\n", errno, strerror(errno));
        _exit(111);
    }
    int st = 0;
    while (waitpid(p, &st, 0) > 0) {
        if (WIFSTOPPED(st)) {
            int sig = WSTOPSIG(st);
            printf("  stop sig=%d\n", sig);
            if (sig == SIGSYS) {
                siginfo_t si;
                memset(&si, 0, sizeof si);
                if (ptrace(PTRACE_GETSIGINFO, p, 0, &si) == 0)
                    printf("  SIGSYS code=%d syscall=%d addr=%p\n",
                           si.si_code, si.si_syscall, si.si_addr);
                ptrace(PTRACE_CONT, p, 0, 0);
                break;
            }
            ptrace(PTRACE_CONT, p, 0, sig == SIGTRAP ? 0 : sig);
            continue;
        }
        if (WIFEXITED(st)) printf("  proot exit=%d\n", WEXITSTATUS(st));
        else if (WIFSIGNALED(st)) printf("  proot signal %d\n", WTERMSIG(st));
        break;
    }
    printf("probe3 done\n");
    return 0;
}
