// Membuat ioctl DTR/RTS (TIOCMGET, TIOCMSET, TIOCMBIS, TIOCMBIC) bekerja pada port virtual MhyOs.
// pty biasa tidak punya garis modem, jadi perubahan garis diteruskan ke serialbridge lalu ke papan USB asli.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <sys/un.h>

static int (*real_ioctl)(int, unsigned long, ...);
static int lines = TIOCM_DTR | TIOCM_RTS;

static int is_bridge(int fd) {
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISCHR(st.st_mode)) return 0;
    FILE *f = fopen("/run/linuxtab/serial.dev", "r");
    if (!f) return 0;
    unsigned ma = 0, mi = 0;
    int ok = fscanf(f, "%u:%u", &ma, &mi) == 2;
    fclose(f);
    return ok && major(st.st_rdev) == ma && minor(st.st_rdev) == mi;
}

static void tell(void) {
    int s = socket(AF_UNIX, SOCK_STREAM, 0);
    if (s < 0) return;
    struct sockaddr_un a;
    memset(&a, 0, sizeof a);
    a.sun_family = AF_UNIX;
    strncpy(a.sun_path, "/run/linuxtab/serial.ctl", sizeof a.sun_path - 1);
    if (connect(s, (struct sockaddr *)&a, sizeof a) == 0) {
        char b[32];
        int n = snprintf(b, sizeof b, "L %d %d\n", !!(lines & TIOCM_DTR), !!(lines & TIOCM_RTS));
        if (write(s, b, n) < 0) { }
        usleep(2000);
    }
    close(s);
}

int ioctl(int fd, unsigned long req, ...) {
    va_list ap;
    va_start(ap, req);
    void *arg = va_arg(ap, void *);
    va_end(ap);
    if (!real_ioctl) real_ioctl = (int (*)(int, unsigned long, ...))dlsym(RTLD_NEXT, "ioctl");
    if ((req == TIOCMGET || req == TIOCMSET || req == TIOCMBIS || req == TIOCMBIC) && arg && is_bridge(fd)) {
        int *v = (int *)arg;
        if (req == TIOCMGET) { *v = lines | TIOCM_CTS | TIOCM_DSR | TIOCM_CD; return 0; }
        if (req == TIOCMSET) lines = *v & (TIOCM_DTR | TIOCM_RTS);
        if (req == TIOCMBIS) lines |= *v & (TIOCM_DTR | TIOCM_RTS);
        if (req == TIOCMBIC) lines &= ~(*v & (TIOCM_DTR | TIOCM_RTS));
        tell();
        return 0;
    }
    return real_ioctl(fd, req, arg);
}
