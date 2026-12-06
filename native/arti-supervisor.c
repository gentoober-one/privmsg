/* Bind the private Arti process to its supervising app thread and optionally
 * hold a POSIX lock across exec. This code does no cryptographic operations. */
#define _GNU_SOURCE
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <signal.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

static int lock_state(const char *path) {
    struct stat st;
    struct flock lock = {0};
    int fd;
    if (path[0] != '/') return -1;
    fd = open(path, O_RDWR | O_CREAT | O_NOFOLLOW, 0600);
    if (fd < 0) return -1;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_uid != getuid() ||
        st.st_nlink != 1 || fchmod(fd, 0600) != 0 || fcntl(fd, F_SETFD, 0) != 0) {
        close(fd);
        return -1;
    }
    lock.l_type = F_WRLCK;
    lock.l_whence = SEEK_SET;
    if (fcntl(fd, F_SETLK, &lock) != 0) {
        close(fd);
        return -1;
    }
    /* Keep this descriptor open through exec so Arti owns the lock. */
    return fd;
}

int main(int argc, char **argv) {
    int lock_fd = -1;
    if (argc < 3 || argv[2] == NULL || argv[2][0] != '/') return 127;
    pid_t parent = getppid();
    if (parent <= 1) return 127;
    if (prctl(PR_SET_PDEATHSIG, SIGKILL, 0, 0, 0) != 0) return 127;
    if (getppid() != parent) return 127;
    if (strcmp(argv[1], "-") != 0) {
        lock_fd = lock_state(argv[1]);
        if (lock_fd < 0) return 126;
    }
    if (getppid() != parent) return 127;
    if (lock_fd >= 0 && getenv("PRIVMSG_REPORT_CHILD_PID") != NULL &&
        dprintf(STDOUT_FILENO, "privmsg-child %ld\n", (long)getpid()) < 0) return 127;
    execv(argv[2], &argv[2]);
    if (lock_fd >= 0) close(lock_fd);
    return 127;
}
