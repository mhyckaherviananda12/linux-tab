"""Membuat cv2.VideoCapture(0) dan (1) di MhyOs memakai kamera tablet.

Android tidak memberi /dev/video0 ke Linux, jadi kamera dikirim aplikasi MhyOs sebagai aliran MJPEG di
http://127.0.0.1:8090. Indeks 0 kamera depan (seperti webcam laptop), indeks 1 kamera belakang, indeks 2 webcam USB.
Aplikasi selain OpenCV (Chromium, ffmpeg, GStreamer) memakai /dev/video0 sampai /dev/video2 dari pustaka mhyos-v4l2.
Atur MHYOS_CAM_V4L2=1 supaya OpenCV juga memakai /dev/video lewat pustaka itu.
Ukuran bawaan 640x480, bisa diubah dengan variabel MHYOS_CAM_SIZE, misalnya 1280x720.
"""
import importlib.abc
import importlib.util
import os
import sys

BASE = os.environ.get('MHYOS_CAM_URL', 'http://127.0.0.1:8090/video')


def url_for(index):
    w, h = (os.environ.get('MHYOS_CAM_SIZE', '640x480').lower().split('x') + ['480'])[:2]
    cam = {1: 'back', 2: 'external'}.get(index, 'front')
    return '%s?cam=%s&w=%s&h=%s' % (BASE, cam, w, h)


def _patch(cv2):
    if getattr(cv2, '_mhyos_kamera', False) or not hasattr(cv2, 'VideoCapture'):
        return
    Orig = cv2.VideoCapture

    def _map(args):
        args = list(args)
        if args and isinstance(args[0], int) and args[0] in (0, 1, 2, -1) and os.environ.get('MHYOS_CAM_V4L2') != '1':
            args[0] = url_for(max(args[0], 0))
            if len(args) > 1 and isinstance(args[1], int):
                args[1] = cv2.CAP_FFMPEG
        return args

    # Fungsi pembuat, bukan subkelas: subkelas objek OpenCV bisa membuat Python crash saat keluar
    def VideoCapture(*args, **kw):
        return Orig(*_map(args), **kw)

    VideoCapture.__doc__ = Orig.__doc__
    cv2._VideoCaptureAsli = Orig
    cv2.VideoCapture = VideoCapture
    cv2._mhyos_kamera = True


class _Finder(importlib.abc.MetaPathFinder):
    busy = False

    def find_spec(self, name, path=None, target=None):
        if name != 'cv2' or self.busy:
            return None
        self.busy = True
        try:
            spec = importlib.util.find_spec('cv2')
        finally:
            self.busy = False
        if spec is None or spec.loader is None or not hasattr(spec.loader, 'exec_module'):
            return spec
        orig = spec.loader.exec_module

        def exec_module(module):
            orig(module)
            _patch(sys.modules.get('cv2', module))

        spec.loader.exec_module = exec_module
        return spec


if 'cv2' in sys.modules:
    _patch(sys.modules['cv2'])
elif not any(isinstance(f, _Finder) for f in sys.meta_path):
    sys.meta_path.insert(0, _Finder())
