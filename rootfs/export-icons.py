#!/usr/bin/env python3
# Mengambil ikon setiap aplikasi dari rootfs (tema Fluent dulu, lalu hicolor dan pixmaps) untuk taskbar Android.
import json, os, shutil, sys

root, apps_json, out, theme = sys.argv[1:5]
os.makedirs(out, exist_ok=True)

def real(p):
    """Ikuti symlink di dalam rootfs, bukan di sistem host."""
    for _ in range(20):
        full = root + p
        if not os.path.islink(full):
            return full if os.path.isfile(full) else None
        t = os.readlink(full)
        p = t if t.startswith('/') else os.path.normpath(os.path.join(os.path.dirname(p), t))
    return None

themes = [theme, theme + '-light', 'hicolor', 'Adwaita']
sizes = ['scalable', '256x256', '256', '192x192', '128x128', '128', '96x96', '64x64', '64', '48x48', '48']
cats = ['apps', 'places', 'devices', 'categories', 'mimetypes', 'actions', 'status']

def find(name, brand=False):
    if brand:
        # Ikon asli aplikasinya sendiri, resolusi terbesar dulu
        for sz in ('scalable', '1024x1024', '512x512', '256x256', '192x192', '128x128'):
            for ext in ('.svg', '.png'):
                f = real(f'/usr/share/icons/hicolor/{sz}/apps/{name}{ext}')
                if f:
                    return f, ext
        for d in ('/usr/share/pixmaps', '/opt/arduino/lib/icons/256x256/apps', '/opt/arduino/lib/icons/128x128/apps'):
            for ext in ('.svg', '.png'):
                f = real(f'{d}/{name}{ext}')
                if f:
                    return f, ext
    for th in themes:
        for sz in sizes:
            for c in cats:
                for d in (f'/usr/share/icons/{th}/{sz}/{c}', f'/usr/share/icons/{th}/{c}/{sz}'):
                    for ext in ('.svg', '.png'):
                        f = real(f'{d}/{name}{ext}')
                        if f:
                            return f, ext
    for ext in ('.svg', '.png'):
        for d in ('/usr/share/pixmaps', '/opt/arduino-ide'):
            f = real(f'{d}/{name}{ext}')
            if f:
                return f, ext
    return None, None

apps = json.load(open(apps_json))['apps']
idx = {}
for a in apps:
    if a.get('svg'):
        continue
    for n in a.get('icons', []):
        f, ext = find(n, a.get('brand', False))
        if f:
            dst = a['id'] + ext
            shutil.copyfile(f, os.path.join(out, dst))
            idx[a['id']] = dst
            print('IKON', a['id'], '<-', f[len(root):])
            break
    else:
        print('IKON TIDAK ADA', a['id'])
json.dump(idx, open(os.path.join(out, 'index.json'), 'w'), indent=1)
