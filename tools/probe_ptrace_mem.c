// Проба: разрешён ли в домене приложения ptrace-доступ к памяти своего ребёнка.
// proot именно так правит память трассируемого процесса; если POKEDATA молча
// отказывает, proot «работает», а трассируемый умирает с SIGSEGV.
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

int main(void) {
    pid_t pid = fork();
    if (pid == 0) {
        raise(SIGSTOP);
        _exit(0);
    }
    int status = 0;
    waitpid(pid, &status, 0);
    printf("child stopped=%d\n", WIFSTOPPED(status));

    errno = 0;
    long r = ptrace(PTRACE_ATTACH, pid, 0, 0);
    printf("PTRACE_ATTACH=%ld errno=%d(%s)\n", r, errno, strerror(errno));
    waitpid(pid, &status, 0);

    long word = 0;
    errno = 0;
    word = ptrace(PTRACE_PEEKDATA, pid, (void *)0x1234, 0);
    printf("PTRACE_PEEKDATA=%ld errno=%d(%s)\n", word, errno, strerror(errno));

    errno = 0;
    r = ptrace(PTRACE_POKEDATA, pid, (void *)0x1234, word);
    printf("PTRACE_POKEDATA=%ld errno=%d(%s)\n", r, errno, strerror(errno));

    errno = 0;
    r = ptrace(PTRACE_POKETEXT, pid, (void *)0x1234, word);
    printf("PTRACE_POKETEXT=%ld errno=%d(%s)\n", r, errno, strerror(errno));

    struct iovec local = { &word, sizeof(word) };
    struct iovec remote = { (void *)0x1234, sizeof(word) };
    errno = 0;
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    printf("process_vm_readv=%zd errno=%d(%s)\n", n, errno, strerror(errno));

    errno = 0;
    n = process_vm_writev(pid, &local, 1, &remote, 1, 0);
    printf("process_vm_writev=%zd errno=%d(%s)\n", n, errno, strerror(errno));

    kill(pid, SIGKILL);
    waitpid(pid, &status, 0);
    printf("done\n");
    return 0;
}
