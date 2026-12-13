#define _GNU_SOURCE
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include <unistd.h>
#include <signal.h>
#include <sys/wait.h>
#include <sys/ptrace.h>
#include <sys/personality.h>

static const char *APP = "/data/user/0/com.ridmark.agentbridgehub/files/alpine/rootfs";

static void seccomp_line(void) {
    FILE *f = fopen("/proc/self/status", "r");
    if (!f) { printf("status: open errno=%d\n", errno); return; }
    char l[256];
    while (fgets(l, sizeof l, f)) {
        if (!strncmp(l, "Seccomp", 7) || !strncmp(l, "Uid:", 4)) printf("%s", l);
    }
    fclose(f);
}

static void try_exec(const char *path) {
    pid_t p = fork();
    if (p == 0) {
        execl(path, path, "ok", (char *)0);
        printf("  exec %s: errno=%d (%s)\n", path, errno, strerror(errno));
        _exit(111);
    }
    int st = 0;
    waitpid(p, &st, 0);
    if (WIFEXITED(st)) printf("  exec %s: exit=%d\n", path, WEXITSTATUS(st));
    else if (WIFSIGNALED(st)) printf("  exec %s: killed by signal %d\n", path, WTERMSIG(st));
    else printf("  exec %s: status=%d\n", path, st);
}

int main(void) {
    setvbuf(stdout, NULL, _IONBF, 0);
    printf("probe start\n");
    seccomp_line();

    char buf[512];
    snprintf(buf, sizeof buf, "%s/bin/busybox", APP);
    printf("exec rootfs busybox:\n");
    try_exec(buf);

    printf("exec system true:\n");
    try_exec("/system/bin/true");

    pid_t p = fork();
    if (p == 0) {
        errno = 0;
        long r = ptrace(PTRACE_TRACEME, 0, 0, 0);
        printf("  ptrace_me=%ld errno=%d\n", r, errno);
        raise(SIGSTOP);
        _exit(0);
    }
    int st = 0;
    waitpid(p, &st, 0);
    errno = 0;
    long r = ptrace(PTRACE_CONT, p, 0, 0);
    printf("  ptrace_cont=%ld errno=%d\n", r, errno);
    waitpid(p, &st, 0);

    errno = 0;
    printf("personality_get=%d errno=%d\n", personality(0xffffffff), errno);
    printf("probe done\n");
    return 0;
}
