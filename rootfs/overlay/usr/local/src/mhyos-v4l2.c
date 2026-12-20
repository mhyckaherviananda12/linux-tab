// Kamera virtual MhyOs. Android tidak memberi /dev/video* ke Linux, jadi pustaka ini (LD_PRELOAD) membuat
// /dev/video0 (kamera depan), /dev/video1 (kamera belakang), dan /dev/video2 (webcam USB bila ada) tampak seperti
// webcam V4L2 biasa. Gambarnya diambil dari aliran MJPEG aplikasi MhyOs di http://127.0.0.1:8090.
// Mendukung format MJPG dan YUYV dengan buffer mmap, cukup untuk Chromium, ffmpeg, GStreamer, dan OpenCV.
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/videodev2.h>
#include <netinet/in.h>
#include <pthread.h>
#include <setjmp.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/sysmacros.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
#include <jpeglib.h>

#ifndef KERNEL_VERSION
#define KERNEL_VERSION(a, b, c) (((a) << 16) + ((b) << 8) + (c))
#endif

#define MAXFD 4096
#define MAXBUF 8
#define HOSTPORT 8090

static const char *CAMNAME[3] = {"Kamera depan MhyOs", "Kamera belakang MhyOs", "Webcam USB MhyOs"};
static const char *CAMQ[3] = {"front", "back", "external"};
static const int SIZES[][2] = {{640, 480}, {1280, 720}, {320, 240}, {1920, 1080}};
#define NSIZES 4
static const uint32_t FMTS[2] = {V4L2_PIX_FMT_MJPEG, V4L2_PIX_FMT_YUYV};

struct buf { void *addr; size_t len; int queued, done; uint32_t used, seq; struct timeval ts; };
struct cam {
    int used, idx, flags, efd;
    uint32_t fmt; int w, h; size_t sizeimage;
    int nbuf; struct buf b[MAXBUF];
    int streaming, stop; uint32_t seq;
    pthread_t th; pthread_mutex_t mu; pthread_cond_t cv;
};
static struct cam *cams[MAXFD];
static volatile int ncams;  // jumlah kamera terbuka, supaya munmap biasa tidak perlu memeriksa daftar
static pthread_mutex_t gmu = PTHREAD_MUTEX_INITIALIZER;

#define REAL(name, ret, ...) static ret (*real_##name)(__VA_ARGS__); \
    static void load_##name(void) { if (!real_##name) real_##name = dlsym(RTLD_NEXT, #name); }
REAL(open, int, const char *, int, ...)
REAL(open64, int, const char *, int, ...)
REAL(openat, int, int, const char *, int, ...)
REAL(openat64, int, int, const char *, int, ...)
REAL(__open_2, int, const char *, int)
REAL(__open64_2, int, const char *, int)
REAL(close, int, int)
REAL(ioctl, int, int, unsigned long, ...)
REAL(mmap, void *, void *, size_t, int, int, int, off_t)
REAL(mmap64, void *, void *, size_t, int, int, int, off64_t)
REAL(munmap, int, void *, size_t)
REAL(stat, int, const char *, struct stat *)
REAL(lstat, int, const char *, struct stat *)
REAL(fstat, int, int, struct stat *)
REAL(fstatat, int, int, const char *, struct stat *, int)
REAL(stat64, int, const char *, struct stat64 *)
REAL(lstat64, int, const char *, struct stat64 *)
REAL(fstat64, int, int, struct stat64 *)
REAL(fstatat64, int, int, const char *, struct stat64 *, int)
REAL(access, int, const char *, int)
REAL(faccessat, int, int, const char *, int, int)
REAL(opendir, DIR *, const char *)
REAL(closedir, int, DIR *)
REAL(readdir, struct dirent *, DIR *)
REAL(readdir64, struct dirent64 *, DIR *)
REAL(read, ssize_t, int, void *, size_t)
REAL(readlink, ssize_t, const char *, char *, size_t)
REAL(statx, int, int, const char *, int, unsigned int, struct statx *)

static ssize_t efd_read(int fd, uint64_t *v) { return syscall(SYS_read, fd, v, 8); }

/* ---------------- Perangkat yang tersedia ---------------- */

static int ndev = -1;
static int http_get(const char *path, char *out, int max, int timeout_ms);
static void dbg(const char *fmt, ...);

static int devcount(void) {
    if (ndev >= 0) return ndev;
    ndev = 2;
    if (getenv("MHYOS_CAM_OFF")) { ndev = 0; return 0; }
    char b[2048];
    if (http_get("/info", b, sizeof b, 400) > 0 && strstr(b, "external")) ndev = 3;
    return ndev;
}

// Mengembalikan indeks kamera untuk /dev/videoN, atau -1
static int camidx(const char *p) {
    if (!p) return -1;
    if (strncmp(p, "/dev/video", 10) != 0) return -1;
    const char *n = p + 10;
    if (n[0] < '0' || n[0] > '9' || n[1] != 0) return -1;
    int i = n[0] - '0';
    return i < devcount() ? i : -1;
}
static int sysname(const char *p) {
    if (!p) return -1;
    if (strncmp(p, "/sys/class/video4linux/video", 28) != 0) return -1;
    const char *n = p + 28;
    if (n[0] < '0' || n[0] > '9' || strcmp(n + 1, "/name") != 0) return -1;
    int i = n[0] - '0';
    return i < devcount() ? i : -1;
}

/* ---------------- HTTP MJPEG ---------------- */

static int connect_local(int timeout_ms) {
    int s = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (s < 0) return -1;
    struct timeval tv = {timeout_ms / 1000, (timeout_ms % 1000) * 1000};
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof tv);
    struct sockaddr_in a = {0};
    a.sin_family = AF_INET;
    a.sin_port = htons(HOSTPORT);
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (connect(s, (struct sockaddr *)&a, sizeof a) != 0) { load_close(); real_close(s); return -1; }
    return s;
}

static int http_get(const char *path, char *out, int max, int timeout_ms) {
    int s = connect_local(timeout_ms);
    if (s < 0) return -1;
    char req[256];
    int n = snprintf(req, sizeof req, "GET %s HTTP/1.0\r\nHost: 127.0.0.1\r\n\r\n", path);
    if (write(s, req, n) != n) { load_close(); real_close(s); return -1; }
    int got = 0, r;
    while (got < max - 1 && (r = read(s, out + got, max - 1 - got)) > 0) got += r;
    out[got] = 0;
    load_close();
    real_close(s);
    return got;
}

struct rd { int s; char b[65536]; int pos, len; };
static int rd_byte(struct rd *r) {
    if (r->pos >= r->len) {
        r->len = read(r->s, r->b, sizeof r->b);
        r->pos = 0;
        if (r->len <= 0) return -1;
    }
    return (unsigned char)r->b[r->pos++];
}
static int rd_line(struct rd *r, char *out, int max) {
    int n = 0, c;
    while ((c = rd_byte(r)) >= 0) {
        if (c == '\n') break;
        if (n < max - 1 && c != '\r') out[n++] = c;
    }
    out[n] = 0;
    return c < 0 && n == 0 ? -1 : n;
}
static int rd_n(struct rd *r, unsigned char *dst, int n) {
    int got = 0;
    while (got < n) {
        if (r->pos < r->len) {
            int k = r->len - r->pos;
            if (k > n - got) k = n - got;
            memcpy(dst + got, r->b + r->pos, k);
            r->pos += k;
            got += k;
        } else {
            r->len = read(r->s, r->b, sizeof r->b);
            r->pos = 0;
            if (r->len <= 0) return -1;
        }
    }
    return got;
}

/* ---------------- JPEG ---------------- */

struct jerr { struct jpeg_error_mgr pub; jmp_buf jb; };
static void jerr_exit(j_common_ptr c) { longjmp(((struct jerr *)c->err)->jb, 1); }

static unsigned char *decode(const unsigned char *j, size_t n, int *w, int *h) {
    struct jpeg_decompress_struct c;
    struct jerr e;
    unsigned char *rgb = NULL;
    c.err = jpeg_std_error(&e.pub);
    e.pub.error_exit = jerr_exit;
    if (setjmp(e.jb)) { jpeg_destroy_decompress(&c); free(rgb); return NULL; }
    jpeg_create_decompress(&c);
    jpeg_mem_src(&c, j, n);
    jpeg_read_header(&c, TRUE);
    c.out_color_space = JCS_RGB;
    jpeg_start_decompress(&c);
    *w = c.output_width;
    *h = c.output_height;
    rgb = malloc((size_t)*w * *h * 3);
    while (c.output_scanline < c.output_height) {
        unsigned char *row = rgb + (size_t)c.output_scanline * *w * 3;
        jpeg_read_scanlines(&c, &row, 1);
    }
    jpeg_finish_decompress(&c);
    jpeg_destroy_decompress(&c);
    return rgb;
}

static size_t encode(const unsigned char *rgb, int w, int h, unsigned char *dst, size_t max) {
    struct jpeg_compress_struct c;
    struct jerr e;
    unsigned char *mem = NULL;
    unsigned long len = 0;
    c.err = jpeg_std_error(&e.pub);
    e.pub.error_exit = jerr_exit;
    if (setjmp(e.jb)) { jpeg_destroy_compress(&c); free(mem); return 0; }
    jpeg_create_compress(&c);
    jpeg_mem_dest(&c, &mem, &len);
    c.image_width = w;
    c.image_height = h;
    c.input_components = 3;
    c.in_color_space = JCS_RGB;
    jpeg_set_defaults(&c);
    jpeg_set_quality(&c, 85, TRUE);
    jpeg_start_compress(&c, TRUE);
    while (c.next_scanline < c.image_height) {
        JSAMPROW row = (JSAMPROW)(rgb + (size_t)c.next_scanline * w * 3);
        jpeg_write_scanlines(&c, &row, 1);
    }
    jpeg_finish_compress(&c);
    jpeg_destroy_compress(&c);
    size_t n = len < max ? len : 0;
    if (n) memcpy(dst, mem, n);
    free(mem);
    return n;
}

// Skala tetangga terdekat dengan potong tengah supaya rasio tidak penyok
static unsigned char *fit(const unsigned char *src, int sw, int sh, int w, int h) {
    unsigned char *d = malloc((size_t)w * h * 3);
    double sr = (double)sw / sh, dr = (double)w / h;
    double cw = sw, ch = sh, ox = 0, oy = 0;
    if (sr > dr) { cw = sh * dr; ox = (sw - cw) / 2; } else { ch = sw / dr; oy = (sh - ch) / 2; }
    for (int y = 0; y < h; y++) {
        int yy = (int)(oy + (y + .5) * ch / h);
        if (yy >= sh) yy = sh - 1;
        const unsigned char *srow = src + (size_t)yy * sw * 3;
        unsigned char *drow = d + (size_t)y * w * 3;
        for (int x = 0; x < w; x++) {
            int xx = (int)(ox + (x + .5) * cw / w);
            if (xx >= sw) xx = sw - 1;
            memcpy(drow + x * 3, srow + xx * 3, 3);
        }
    }
    return d;
}

static void to_yuyv(const unsigned char *rgb, int w, int h, unsigned char *out) {
    for (int i = 0; i < w * h; i += 2) {
        const unsigned char *p = rgb + i * 3, *q = p + 3;
        int y0 = (77 * p[0] + 150 * p[1] + 29 * p[2]) >> 8;
        int y1 = (77 * q[0] + 150 * q[1] + 29 * q[2]) >> 8;
        int r = (p[0] + q[0]) / 2, g = (p[1] + q[1]) / 2, b = (p[2] + q[2]) / 2;
        int u = ((-43 * r - 85 * g + 128 * b) >> 8) + 128;
        int v = ((128 * r - 107 * g - 21 * b) >> 8) + 128;
        out[i * 2] = y0;
        out[i * 2 + 1] = u < 0 ? 0 : u > 255 ? 255 : u;
        out[i * 2 + 2] = y1;
        out[i * 2 + 3] = v < 0 ? 0 : v > 255 ? 255 : v;
    }
}

/* ---------------- Benang penangkap gambar ---------------- */

static void *grabber(void *arg) {
    struct cam *c = arg;
    unsigned char *jpg = malloc(8 << 20);
    while (1) {
        pthread_mutex_lock(&c->mu);
        int stop = c->stop;
        int w = c->w, h = c->h;
        pthread_mutex_unlock(&c->mu);
        if (stop) break;
        int s = connect_local(4000);
        if (s < 0) { usleep(500000); continue; }
        char req[256];
        int n = snprintf(req, sizeof req, "GET /video?cam=%s&w=%d&h=%d HTTP/1.0\r\nHost: 127.0.0.1\r\n\r\n", CAMQ[c->idx], w, h);
        if (write(s, req, n) != n) { load_close(); real_close(s); usleep(500000); continue; }
        struct rd *r = malloc(sizeof *r);
        r->s = s; r->pos = r->len = 0;
        char line[512];
        while (!c->stop) {
            long clen = -1;
            int l;
            while ((l = rd_line(r, line, sizeof line)) >= 0) {
                if (l == 0 && clen >= 0) break;
                if (!strncasecmp(line, "Content-Length:", 15)) clen = atol(line + 15);
            }
            if (l < 0 || clen <= 0 || clen > (8 << 20)) break;
            if (rd_n(r, jpg, clen) < 0) break;
            static int nfr;
            if (nfr++ % 30 == 0) dbg("gambar ke-%d dari kamera %s, %ld byte", nfr, CAMQ[c->idx], clen);
            int sw, sh;
            unsigned char *rgb = decode(jpg, clen, &sw, &sh);
            if (!rgb) continue;
            pthread_mutex_lock(&c->mu);
            int bi = -1;
            for (int i = 0; i < c->nbuf; i++) if (c->b[i].queued && !c->b[i].done && (bi < 0 || c->b[i].seq < c->b[bi].seq)) bi = i;
            if (bi >= 0 && c->streaming) {
                struct buf *b = &c->b[bi];
                unsigned char *img = rgb;
                unsigned char *scaled = NULL;
                if (sw != c->w || sh != c->h) img = scaled = fit(rgb, sw, sh, c->w, c->h);
                if (c->fmt == V4L2_PIX_FMT_YUYV) {
                    to_yuyv(img, c->w, c->h, b->addr);
                    b->used = c->w * c->h * 2;
                } else if (!scaled && (size_t)clen <= b->len) {
                    memcpy(b->addr, jpg, clen);
                    b->used = clen;
                } else {
                    b->used = encode(img, c->w, c->h, b->addr, b->len);
                }
                free(scaled);
                gettimeofday(&b->ts, NULL);
                b->seq = c->seq++;
                b->queued = 0;
                b->done = 1;
                uint64_t one = 1;
                if (write(c->efd, &one, 8) < 0) { }
                pthread_cond_broadcast(&c->cv);
            }
            pthread_mutex_unlock(&c->mu);
            free(rgb);
        }
        free(r);
        load_close();
        real_close(s);
        if (!c->stop) usleep(300000);
    }
    free(jpg);
    return NULL;
}

/* ---------------- Buka dan tutup ---------------- */

static int memfd_text(const char *t) {
    int fd = memfd_create("mhyos", MFD_CLOEXEC);
    if (fd < 0) return -1;
    if (write(fd, t, strlen(t)) < 0) { }
    lseek(fd, 0, SEEK_SET);
    return fd;
}

static int open_cam(int idx, int flags) {
    dbg("open video%d flags %x", idx, flags);
    int fd = eventfd(0, EFD_SEMAPHORE | ((flags & O_CLOEXEC) ? EFD_CLOEXEC : 0) | ((flags & O_NONBLOCK) ? EFD_NONBLOCK : 0));
    if (fd < 0 || fd >= MAXFD) { if (fd >= 0) { load_close(); real_close(fd); } errno = EMFILE; return -1; }
    struct cam *c = calloc(1, sizeof *c);
    c->used = 1; c->idx = idx; c->flags = flags; c->efd = fd;
    c->fmt = V4L2_PIX_FMT_MJPEG; c->w = 640; c->h = 480; c->sizeimage = 640 * 480 * 2;
    pthread_mutex_init(&c->mu, NULL);
    pthread_cond_init(&c->cv, NULL);
    pthread_mutex_lock(&gmu);
    cams[fd] = c;
    ncams++;
    pthread_mutex_unlock(&gmu);
    return fd;
}

static struct cam *getcam(int fd) { return fd >= 0 && fd < MAXFD ? cams[fd] : NULL; }

static void stop_stream(struct cam *c) {
    pthread_mutex_lock(&c->mu);
    int was = c->streaming;
    c->streaming = 0;
    c->stop = 1;
    pthread_cond_broadcast(&c->cv);
    pthread_mutex_unlock(&c->mu);
    if (was) pthread_join(c->th, NULL);
    pthread_mutex_lock(&c->mu);
    for (int i = 0; i < c->nbuf; i++) c->b[i].queued = c->b[i].done = 0;
    uint64_t v;
    int fl = fcntl(c->efd, F_GETFL);
    fcntl(c->efd, F_SETFL, fl | O_NONBLOCK);
    while (efd_read(c->efd, &v) == 8) { }
    fcntl(c->efd, F_SETFL, fl);
    pthread_mutex_unlock(&c->mu);
}

static void free_bufs(struct cam *c) {
    load_munmap();
    for (int i = 0; i < c->nbuf; i++) if (c->b[i].addr) real_munmap(c->b[i].addr, c->b[i].len);
    c->nbuf = 0;
    memset(c->b, 0, sizeof c->b);
}

static int path_open(const char *p, int flags, int *handled) {
    int i = camidx(p);
    if (i >= 0) { *handled = 1; return open_cam(i, flags); }
    i = sysname(p);
    if (i >= 0) { *handled = 1; char t[64]; snprintf(t, sizeof t, "%s\n", CAMNAME[i]); return memfd_text(t); }
    *handled = 0;
    return -1;
}

#define MODEARG mode_t mode = 0; if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); }
int open(const char *p, int flags, ...) { MODEARG int h, r = path_open(p, flags, &h); if (h) return r; load_open(); return real_open(p, flags, mode); }
int open64(const char *p, int flags, ...) { MODEARG int h, r = path_open(p, flags, &h); if (h) return r; load_open64(); return real_open64(p, flags, mode); }
int openat(int d, const char *p, int flags, ...) { MODEARG int h, r = path_open(p, flags, &h); if (h) return r; load_openat(); return real_openat(d, p, flags, mode); }
int openat64(int d, const char *p, int flags, ...) { MODEARG int h, r = path_open(p, flags, &h); if (h) return r; load_openat64(); return real_openat64(d, p, flags, mode); }
int __open_2(const char *p, int flags) { int h, r = path_open(p, flags, &h); if (h) return r; load___open_2(); return real___open_2(p, flags); }
int __open64_2(const char *p, int flags) { int h, r = path_open(p, flags, &h); if (h) return r; load___open64_2(); return real___open64_2(p, flags); }

int close(int fd) {
    struct cam *c = getcam(fd);
    if (c) {
        stop_stream(c);
        free_bufs(c);
        pthread_mutex_lock(&gmu);
        cams[fd] = NULL;
        ncams--;
        pthread_mutex_unlock(&gmu);
        free(c);
    }
    load_close();
    return real_close(fd);
}

/* ---------------- stat, akses, dan daftar /dev ---------------- */

static void fake_st(struct stat *st, int idx) {
    memset(st, 0, sizeof *st);
    st->st_mode = S_IFCHR | 0666;
    st->st_rdev = makedev(81, idx);
    st->st_dev = makedev(0, 5);
    st->st_ino = 900000 + idx;
    st->st_nlink = 1;
    st->st_uid = getuid();
    st->st_gid = getgid();
    st->st_blksize = 4096;
}
#define STATFN(name, T, ...) int name(__VA_ARGS__)
STATFN(stat, struct stat, const char *p, struct stat *st) { int i = camidx(p); if (i >= 0) { fake_st(st, i); return 0; } load_stat(); return real_stat(p, st); }
STATFN(lstat, struct stat, const char *p, struct stat *st) { int i = camidx(p); if (i >= 0) { fake_st(st, i); return 0; } load_lstat(); return real_lstat(p, st); }
STATFN(stat64, struct stat64, const char *p, struct stat64 *st) { int i = camidx(p); if (i >= 0) { fake_st((struct stat *)st, i); return 0; } load_stat64(); return real_stat64(p, st); }
STATFN(lstat64, struct stat64, const char *p, struct stat64 *st) { int i = camidx(p); if (i >= 0) { fake_st((struct stat *)st, i); return 0; } load_lstat64(); return real_lstat64(p, st); }
int fstat(int fd, struct stat *st) { struct cam *c = getcam(fd); if (c) { fake_st(st, c->idx); return 0; } load_fstat(); return real_fstat(fd, st); }
int fstat64(int fd, struct stat64 *st) { struct cam *c = getcam(fd); if (c) { fake_st((struct stat *)st, c->idx); return 0; } load_fstat64(); return real_fstat64(fd, st); }
int fstatat(int d, const char *p, struct stat *st, int f) {
    if (p && !*p && (f & AT_EMPTY_PATH)) { struct cam *c = getcam(d); if (c) { fake_st(st, c->idx); return 0; } }
    int i = camidx(p); if (i >= 0) { fake_st(st, i); return 0; } load_fstatat(); return real_fstatat(d, p, st, f);
}
int fstatat64(int d, const char *p, struct stat64 *st, int f) {
    if (p && !*p && (f & AT_EMPTY_PATH)) { struct cam *c = getcam(d); if (c) { fake_st((struct stat *)st, c->idx); return 0; } }
    int i = camidx(p); if (i >= 0) { fake_st((struct stat *)st, i); return 0; } load_fstatat64(); return real_fstatat64(d, p, st, f);
}
// Kamera ini hanya mendukung streaming mmap, bukan read()
ssize_t read(int fd, void *b, size_t n) {
    if (getcam(fd)) { errno = EINVAL; return -1; }
    load_read();
    return real_read(fd, b, n);
}
ssize_t readlink(const char *p, char *b, size_t n) {
    if (camidx(p) >= 0) { errno = EINVAL; return -1; }
    load_readlink();
    return real_readlink(p, b, n);
}
int statx(int d, const char *p, int f, unsigned int mask, struct statx *sx) {
    int i = camidx(p);
    struct cam *c = (p && !*p && (f & AT_EMPTY_PATH)) ? getcam(d) : NULL;
    if (c) i = c->idx;
    if (i >= 0) {
        memset(sx, 0, sizeof *sx);
        sx->stx_mask = STATX_BASIC_STATS;
        sx->stx_mode = S_IFCHR | 0666;
        sx->stx_nlink = 1;
        sx->stx_uid = getuid();
        sx->stx_gid = getgid();
        sx->stx_ino = 900000 + i;
        sx->stx_blksize = 4096;
        sx->stx_rdev_major = 81;
        sx->stx_rdev_minor = i;
        return 0;
    }
    load_statx();
    return real_statx(d, p, f, mask, sx);
}
// ABI stat lama glibc yang masih dipakai sebagian program (misalnya Chromium)
#define XSTAT(name, T) \
    int name(int ver, const char *p, T *st) { \
        int i = camidx(p); if (i >= 0) { fake_st((struct stat *)st, i); return 0; } \
        static int (*r)(int, const char *, T *); if (!r) r = dlsym(RTLD_NEXT, #name); \
        if (!r) { errno = ENOSYS; return -1; } return r(ver, p, st); }
XSTAT(__xstat, struct stat)
XSTAT(__lxstat, struct stat)
XSTAT(__xstat64, struct stat64)
XSTAT(__lxstat64, struct stat64)
#define FXSTAT(name, T) \
    int name(int ver, int fd, T *st) { \
        struct cam *c = getcam(fd); if (c) { fake_st((struct stat *)st, c->idx); return 0; } \
        static int (*r)(int, int, T *); if (!r) r = dlsym(RTLD_NEXT, #name); \
        if (!r) { errno = ENOSYS; return -1; } return r(ver, fd, st); }
FXSTAT(__fxstat, struct stat)
FXSTAT(__fxstat64, struct stat64)
int __fxstatat64(int ver, int d, const char *p, struct stat64 *st, int f) {
    int i = camidx(p); if (i >= 0) { fake_st((struct stat *)st, i); return 0; }
    static int (*r)(int, int, const char *, struct stat64 *, int); if (!r) r = dlsym(RTLD_NEXT, "__fxstatat64");
    if (!r) { errno = ENOSYS; return -1; } return r(ver, d, p, st, f);
}

int access(const char *p, int m) { if (camidx(p) >= 0) return 0; load_access(); return real_access(p, m); }
int faccessat(int d, const char *p, int m, int f) { if (camidx(p) >= 0) return 0; load_faccessat(); return real_faccessat(d, p, m, f); }

// Menyisipkan video0, video1, (video2) ke daftar isi /dev
#define MAXDIR 64
static struct { DIR *d; int extra; } dirs[MAXDIR];
static struct dirent fake_de;
static struct dirent64 fake_de64;
DIR *opendir(const char *p) {
    load_opendir();
    DIR *d = real_opendir(p);
    if (d && p && (!strcmp(p, "/dev") || !strcmp(p, "/dev/")) && devcount() > 0) {
        pthread_mutex_lock(&gmu);
        for (int i = 0; i < MAXDIR; i++) if (!dirs[i].d) { dirs[i].d = d; dirs[i].extra = 0; break; }
        pthread_mutex_unlock(&gmu);
    }
    return d;
}
int closedir(DIR *d) {
    pthread_mutex_lock(&gmu);
    for (int i = 0; i < MAXDIR; i++) if (dirs[i].d == d) dirs[i].d = NULL;
    pthread_mutex_unlock(&gmu);
    load_closedir();
    return real_closedir(d);
}
static int dir_slot(DIR *d) { for (int i = 0; i < MAXDIR; i++) if (dirs[i].d == d) return i; return -1; }
struct dirent *readdir(DIR *d) {
    load_readdir();
    struct dirent *e = real_readdir(d);
    if (e) return e;
    int s = dir_slot(d);
    if (s < 0 || dirs[s].extra >= devcount()) return NULL;
    memset(&fake_de, 0, sizeof fake_de);
    fake_de.d_ino = 900000 + dirs[s].extra;
    fake_de.d_type = DT_CHR;
    fake_de.d_reclen = sizeof fake_de;
    snprintf(fake_de.d_name, sizeof fake_de.d_name, "video%d", dirs[s].extra++);
    return &fake_de;
}
struct dirent64 *readdir64(DIR *d) {
    load_readdir64();
    struct dirent64 *e = real_readdir64(d);
    if (e) return e;
    int s = dir_slot(d);
    if (s < 0 || dirs[s].extra >= devcount()) return NULL;
    memset(&fake_de64, 0, sizeof fake_de64);
    fake_de64.d_ino = 900000 + dirs[s].extra;
    fake_de64.d_type = DT_CHR;
    fake_de64.d_reclen = sizeof fake_de64;
    snprintf(fake_de64.d_name, sizeof fake_de64.d_name, "video%d", dirs[s].extra++);
    return &fake_de64;
}

/* ---------------- mmap ---------------- */

static void *cam_mmap(struct cam *c, size_t len, off_t off) {
    dbg("mmap video%d len %zu off %lx", c->idx, len, (long)off);
    pthread_mutex_lock(&c->mu);
    void *r = MAP_FAILED;
    for (int i = 0; i < c->nbuf; i++) {
        if ((off_t)(i * 0x1000000L) == off) { r = c->b[i].addr; break; }
    }
    pthread_mutex_unlock(&c->mu);
    if (r == MAP_FAILED) errno = EINVAL;
    (void)len;
    return r;
}
void *mmap(void *a, size_t len, int prot, int fl, int fd, off_t off) {
    struct cam *c = getcam(fd);
    if (c) return cam_mmap(c, len, off);
    load_mmap();
    return real_mmap(a, len, prot, fl, fd, off);
}
void *mmap64(void *a, size_t len, int prot, int fl, int fd, off64_t off) {
    struct cam *c = getcam(fd);
    if (c) return cam_mmap(c, len, off);
    load_mmap64();
    return real_mmap64(a, len, prot, fl, fd, off);
}
static int is_cambuf(void *a) {
    if (!ncams) return 0;
    for (int f = 0; f < MAXFD; f++) {
        struct cam *c = cams[f];
        if (!c) continue;
        for (int i = 0; i < c->nbuf; i++) if (c->b[i].addr == a) return 1;
    }
    return 0;
}
int munmap(void *a, size_t len) {
    if (is_cambuf(a)) return 0;  // dibebaskan saat REQBUFS 0 atau close
    load_munmap();
    return real_munmap(a, len);
}

/* ---------------- ioctl V4L2 ---------------- */

static int nearest(int w, int h) {
    int best = 0;
    long bd = -1;
    for (int i = 0; i < NSIZES; i++) {
        long d = labs((long)SIZES[i][0] * SIZES[i][1] - (long)w * h) + labs(SIZES[i][0] - w) * 4;
        if (bd < 0 || d < bd) { bd = d; best = i; }
    }
    return best;
}
static void fill_fmt(struct cam *c, struct v4l2_pix_format *p) {
    memset(p, 0, sizeof *p);
    p->width = c->w;
    p->height = c->h;
    p->pixelformat = c->fmt;
    p->field = V4L2_FIELD_NONE;
    p->bytesperline = c->fmt == V4L2_PIX_FMT_YUYV ? c->w * 2 : 0;
    p->sizeimage = c->w * c->h * 2;
    p->colorspace = c->fmt == V4L2_PIX_FMT_YUYV ? V4L2_COLORSPACE_SRGB : V4L2_COLORSPACE_JPEG;
}
static void fill_buf(struct cam *c, int i, struct v4l2_buffer *b) {
    uint32_t type = b->type;
    memset(b, 0, sizeof *b);
    b->index = i;
    b->type = type ? type : V4L2_BUF_TYPE_VIDEO_CAPTURE;
    b->memory = V4L2_MEMORY_MMAP;
    b->length = c->b[i].len;
    b->m.offset = i * 0x1000000L;
    b->flags = V4L2_BUF_FLAG_MAPPED | V4L2_BUF_FLAG_TIMESTAMP_MONOTONIC | (c->b[i].queued ? V4L2_BUF_FLAG_QUEUED : 0) | (c->b[i].done ? V4L2_BUF_FLAG_DONE : 0);
    b->field = V4L2_FIELD_NONE;
    b->bytesused = c->b[i].used;
    b->timestamp = c->b[i].ts;
    b->sequence = c->b[i].seq;
}
static int fail(int e) { errno = e; return -1; }

// Catatan pemeriksaan bila MHYOS_V4L2_LOG berisi nama berkas
static void dbg(const char *fmt, ...) {
    static int on = -1;
    static FILE *f;
    if (on < 0) { const char *p = getenv("MHYOS_V4L2_LOG"); on = p && *p; if (on) f = fopen(p, "a"); if (!f) on = 0; }
    if (!on) return;
    va_list ap;
    va_start(ap, fmt);
    fprintf(f, "[%d] ", getpid());
    vfprintf(f, fmt, ap);
    fputc('\n', f);
    fflush(f);
    va_end(ap);
}

static int cam_ioctl(struct cam *c, unsigned long req, void *arg) {
    switch (req) {
    case VIDIOC_QUERYCAP: {
        struct v4l2_capability *q = arg;
        memset(q, 0, sizeof *q);
        strcpy((char *)q->driver, "mhyos");
        snprintf((char *)q->card, sizeof q->card, "%s", CAMNAME[c->idx]);
        snprintf((char *)q->bus_info, sizeof q->bus_info, "platform:mhyos-%d", c->idx);
        q->version = KERNEL_VERSION(6, 1, 0);
        q->device_caps = V4L2_CAP_VIDEO_CAPTURE | V4L2_CAP_STREAMING;
        q->capabilities = q->device_caps | V4L2_CAP_DEVICE_CAPS;
        return 0;
    }
    case VIDIOC_ENUM_FMT: {
        struct v4l2_fmtdesc *f = arg;
        if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || f->index >= 2) return fail(EINVAL);
        uint32_t i = f->index, t = f->type;
        memset(f, 0, sizeof *f);
        f->index = i; f->type = t;
        f->pixelformat = FMTS[i];
        f->flags = i == 0 ? V4L2_FMT_FLAG_COMPRESSED : 0;
        strcpy((char *)f->description, i == 0 ? "Motion-JPEG" : "YUYV 4:2:2");
        return 0;
    }
    case VIDIOC_ENUM_FRAMESIZES: {
        struct v4l2_frmsizeenum *s = arg;
        if ((s->pixel_format != V4L2_PIX_FMT_MJPEG && s->pixel_format != V4L2_PIX_FMT_YUYV) || s->index >= NSIZES) return fail(EINVAL);
        s->type = V4L2_FRMSIZE_TYPE_DISCRETE;
        s->discrete.width = SIZES[s->index][0];
        s->discrete.height = SIZES[s->index][1];
        return 0;
    }
    case VIDIOC_ENUM_FRAMEINTERVALS: {
        struct v4l2_frmivalenum *v = arg;
        if (v->index > 0) return fail(EINVAL);
        v->type = V4L2_FRMIVAL_TYPE_DISCRETE;
        v->discrete.numerator = 1;
        v->discrete.denominator = 30;
        return 0;
    }
    case VIDIOC_G_FMT: {
        struct v4l2_format *f = arg;
        if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return fail(EINVAL);
        pthread_mutex_lock(&c->mu);
        fill_fmt(c, &f->fmt.pix);
        pthread_mutex_unlock(&c->mu);
        return 0;
    }
    case VIDIOC_TRY_FMT:
    case VIDIOC_S_FMT: {
        struct v4l2_format *f = arg;
        if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return fail(EINVAL);
        if (req == VIDIOC_S_FMT && c->nbuf) return fail(EBUSY);
        int k = nearest(f->fmt.pix.width, f->fmt.pix.height);
        struct cam t = *c;
        t.fmt = f->fmt.pix.pixelformat == V4L2_PIX_FMT_YUYV ? V4L2_PIX_FMT_YUYV : V4L2_PIX_FMT_MJPEG;
        t.w = SIZES[k][0];
        t.h = SIZES[k][1];
        fill_fmt(&t, &f->fmt.pix);
        if (req == VIDIOC_S_FMT) {
            pthread_mutex_lock(&c->mu);
            c->fmt = t.fmt; c->w = t.w; c->h = t.h; c->sizeimage = (size_t)t.w * t.h * 2;
            pthread_mutex_unlock(&c->mu);
        }
        return 0;
    }
    case VIDIOC_G_PARM:
    case VIDIOC_S_PARM: {
        struct v4l2_streamparm *p = arg;
        if (p->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return fail(EINVAL);
        memset(&p->parm, 0, sizeof p->parm);
        p->parm.capture.capability = V4L2_CAP_TIMEPERFRAME;
        p->parm.capture.timeperframe.numerator = 1;
        p->parm.capture.timeperframe.denominator = 30;
        p->parm.capture.readbuffers = 0;
        return 0;
    }
    case VIDIOC_ENUMINPUT: {
        struct v4l2_input *in = arg;
        if (in->index > 0) return fail(EINVAL);
        memset(in, 0, sizeof *in);
        strcpy((char *)in->name, "Kamera");
        in->type = V4L2_INPUT_TYPE_CAMERA;
        return 0;
    }
    case VIDIOC_G_INPUT: *(int *)arg = 0; return 0;
    case VIDIOC_S_INPUT: return *(int *)arg == 0 ? 0 : fail(EINVAL);
    case VIDIOC_REQBUFS: {
        struct v4l2_requestbuffers *r = arg;
        if (r->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || r->memory != V4L2_MEMORY_MMAP) return fail(EINVAL);
        if (c->streaming) stop_stream(c);
        pthread_mutex_lock(&c->mu);
        free_bufs(c);
        int n = r->count;
        if (n > MAXBUF) n = MAXBUF;
        if (n > 0 && n < 2) n = 2;
        load_mmap();
        for (int i = 0; i < n; i++) {
            c->b[i].len = (c->sizeimage + 4095) & ~4095UL;
            c->b[i].addr = real_mmap(NULL, c->b[i].len, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
        }
        c->nbuf = n;
        r->count = n;
        r->capabilities = V4L2_BUF_CAP_SUPPORTS_MMAP;
        pthread_mutex_unlock(&c->mu);
        return 0;
    }
    case VIDIOC_QUERYBUF: {
        struct v4l2_buffer *b = arg;
        if (b->index >= (uint32_t)c->nbuf) return fail(EINVAL);
        pthread_mutex_lock(&c->mu);
        fill_buf(c, b->index, b);
        pthread_mutex_unlock(&c->mu);
        return 0;
    }
    case VIDIOC_QBUF: {
        struct v4l2_buffer *b = arg;
        if (b->index >= (uint32_t)c->nbuf || b->memory != V4L2_MEMORY_MMAP) return fail(EINVAL);
        pthread_mutex_lock(&c->mu);
        c->b[b->index].queued = 1;
        c->b[b->index].done = 0;
        c->b[b->index].seq = c->seq + 1000000;  // urutan antre
        fill_buf(c, b->index, b);
        pthread_mutex_unlock(&c->mu);
        return 0;
    }
    case VIDIOC_DQBUF: {
        struct v4l2_buffer *b = arg;
        pthread_mutex_lock(&c->mu);
        int bi;
        while (1) {
            bi = -1;
            for (int i = 0; i < c->nbuf; i++) if (c->b[i].done && (bi < 0 || c->b[i].seq < c->b[bi].seq)) bi = i;
            if (bi >= 0 || !c->streaming) break;
            if (c->flags & O_NONBLOCK) { pthread_mutex_unlock(&c->mu); return fail(EAGAIN); }
            struct timespec ts;
            clock_gettime(CLOCK_REALTIME, &ts);
            ts.tv_sec += 5;
            if (pthread_cond_timedwait(&c->cv, &c->mu, &ts) == ETIMEDOUT) { pthread_mutex_unlock(&c->mu); return fail(EIO); }
        }
        if (bi < 0) { pthread_mutex_unlock(&c->mu); return fail(EINVAL); }
        c->b[bi].done = 0;
        uint64_t v;
        int fl = fcntl(c->efd, F_GETFL);
        fcntl(c->efd, F_SETFL, fl | O_NONBLOCK);
        if (efd_read(c->efd, &v) < 0) { }
        fcntl(c->efd, F_SETFL, fl);
        fill_buf(c, bi, b);
        b->flags &= ~(V4L2_BUF_FLAG_QUEUED | V4L2_BUF_FLAG_DONE);
        pthread_mutex_unlock(&c->mu);
        return 0;
    }
    case VIDIOC_STREAMON: {
        if (!c->nbuf) return fail(EINVAL);
        pthread_mutex_lock(&c->mu);
        if (!c->streaming) {
            c->streaming = 1;
            c->stop = 0;
            pthread_create(&c->th, NULL, grabber, c);
        }
        pthread_mutex_unlock(&c->mu);
        return 0;
    }
    case VIDIOC_STREAMOFF:
        stop_stream(c);
        return 0;
    case VIDIOC_G_PRIORITY: *(uint32_t *)arg = V4L2_PRIORITY_DEFAULT; return 0;
    case VIDIOC_S_PRIORITY: return 0;
    default:
        return fail(ENOTTY);
    }
}

int ioctl(int fd, unsigned long req, ...) {
    va_list ap;
    va_start(ap, req);
    void *arg = va_arg(ap, void *);
    va_end(ap);
    struct cam *c = getcam(fd);
    // Kernel hanya membaca 32 bit nomor ioctl; sebagian program mengirimnya sebagai int bertanda
    if (c) {
        int r = cam_ioctl(c, (unsigned int)req, arg);
        int e = errno;
        if ((unsigned int)req != VIDIOC_DQBUF && (unsigned int)req != VIDIOC_QBUF) dbg("ioctl video%d %08x -> %d errno %d", c->idx, (unsigned int)req, r, r < 0 ? e : 0);
        else if (r < 0) dbg("ioctl video%d %s -> %d errno %d", c->idx, (unsigned int)req == VIDIOC_DQBUF ? "DQBUF" : "QBUF", r, e);
        errno = e;
        return r;
    }
    load_ioctl();
    return real_ioctl(fd, req, arg);
}
