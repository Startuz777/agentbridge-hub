// Проба: работают ли в домене приложения ptrace-операции с памятью своего ребёнка
// (именно на них держится proot). Ребёнок делает PTRACE_TRACEME и уходит в sleep,
// родитель читает его pc через GETREGS, затем PEEKDATA/POKEDATA по этому адресу.
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <errno.h>
#include <string.h>
#include <signal.h>
#include <sys/ptrace.h>
#include <sys/wait.h>
#include <sys/uio.h>
#include <sys/user.h>
#if defined(__aarch64__)
#include <asm/ptrace.h>
#include <elf.h>
#ifndef NT_PRSTATUS
#define NT_PRSTATUS 1
#endif
#endif

int main(void) {
    pid_t pid = fork();
    if (pid == 0) {
        if (ptrace(PTRACE_TRACEME, 0, 0, 0) != 0) {
            printf("child TRACEME failed errno=%d(%s)\n", errno, strerror(errno));
            _exit(1);
        }
        raise(SIGSTOP);
        pause();
        _exit(0);
    }
    int status = 0;
    if (waitpid(pid, &status, 0) < 0) {
        printf("waitpid failed errno=%d(%s)\n", errno, strerror(errno));
        return 1;
    }
    printf("stopped=%d sig=%d\n", WIFSTOPPED(status), WSTOPSIG(status));

    unsigned long pc = 0;
#if defined(__aarch64__)
    struct user_pt_regs regs;
    errno = 0;
    long g = ptrace(PTRACE_GETREGSET, pid, (void *)NT_PRSTATUS, &(struct iovec){ &regs, sizeof(regs) });
    printf("GETREGSET=%ld errno=%d(%s)\n", g, errno, strerror(errno));
    pc = regs.pc;
#else
    struct user_regs_struct regs;
    errno = 0;
    long g = ptrace(PTRACE_GETREGS, pid, 0, &regs);
    printf("GETREGS=%ld errno=%d(%s)\n", g, errno, strerror(errno));
    pc = regs.rip;
#endif
    printf("pc=0x%lx\n", pc);

    errno = 0;
    long word = ptrace(PTRACE_PEEKDATA, pid, (void *)pc, 0);
    printf("PEEKDATA=%ld errno=%d(%s)\n", word, errno, strerror(errno));

    errno = 0;
    long r = ptrace(PTRACE_POKEDATA, pid, (void *)pc, word);
    printf("POKEDATA=%ld errno=%d(%s)\n", r, errno, strerror(errno));

    errno = 0;
    r = ptrace(PTRACE_POKETEXT, pid, (void *)pc, word);
    printf("POKETEXT=%ld errno=%d(%s)\n", r, errno, strerror(errno));

    struct iovec local = { &word, sizeof(word) };
    struct iovec remote = { (void *)pc, sizeof(word) };
    errno = 0;
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    printf("process_vm_readv=%zd errno=%d(%s)\n", n, errno, strerror(errno));

    kill(pid, SIGKILL);
    waitpid(pid, &status, 0);
    printf("done\n");
    return 0;
}
