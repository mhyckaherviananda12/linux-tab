#!/usr/bin/env python3
"""Membuat paket ESP32 untuk Arduino IDE 1.8.19 di MhyOs, dipangkas supaya kecil.
   esp32   core, compiler Xtensa, dan pustaka ESP32
   esp32s3 pustaka ESP32-S3
   esp32c3 compiler RISC-V dan pustaka ESP32-C3"""
import glob, hashlib, json, os, re, shutil, subprocess as sp, sys, zipfile
out, versi = os.path.abspath(sys.argv[1]), sys.argv[2]
CORE = '3.3.13'
W = os.path.abspath('kerja-paket'); shutil.rmtree(W, ignore_errors=True); os.makedirs(W + '/dl')
def sh(*a, **k): print('+', *a, flush=True); sp.run(a, check=True, **k)
sh('git', 'clone', '-q', '--depth', '1', '-b', CORE, 'https://github.com/espressif/arduino-esp32.git', W + '/core')
idx = json.load(open(W + '/core/package/package_esp32_index.template.json'))
def ambil(nama):
    for t in idx['packages'][0]['tools']:
        if t['name'] != nama: continue
        for s in t['systems']:
            if s['host'] != 'aarch64-linux-gnu': continue
            f = W + '/dl/' + s['archiveFileName']; sh('curl', '-fsSL', '--retry', '4', '-o', f, s['url'])
            h = hashlib.sha256(open(f, 'rb').read()).hexdigest(); want = s['checksum'].split(':')[-1]
            assert h == want, (nama, h, want)
            return f
    raise SystemExit('tidak ada ' + nama)
TUJUAN = 'opt/arduino/hardware/esp32/esp32'
def akar(p): d = f'{W}/{p}/{TUJUAN}'; os.makedirs(d, exist_ok=True); return d
rm = lambda *p: [shutil.rmtree(x, ignore_errors=True) if os.path.isdir(x) and not os.path.islink(x) else os.path.lexists(x) and os.remove(x) for g in p for x in glob.glob(g)]

# ---- core ----
A = akar('esp32')
for n in ('platform.txt', 'programmers.txt', 'package.json', 'cores', 'libraries', 'variants', 'tools', 'LICENSE.md'):
    s = f'{W}/core/{n}'
    if os.path.exists(s): (shutil.copytree if os.path.isdir(s) else shutil.copy)(s, f'{A}/{n}')
rm(A + '/tools/*.exe', A + '/tools/pre-commit', A + '/tools/ide-debug/svd', A + '/libraries/*/examples/*/*.png')
# Daftar papan dipangkas ke yang umum, karena 400 papan membuat Arduino IDE lama dibuka
PAPAN = '''esp32 esp32da esp32wrover esp32wroverkit esp32cam esp32doit-devkit-v1 nodemcu-32s lolin32 d1_mini32 firebeetle32 ttgo-lora32
ttgo-t7-v13-mini32 heltec_wifi_lora_32_V3 m5stack_core adafruit_feather_esp32_v2 uPesy_wroom esp32s3 esp32s3box lolin_s3 XIAO_ESP32S3
esp32c3 XIAO_ESP32C3 makergo_c3_supermini nologo_esp32c3_super_mini'''.split()
b = open(W + '/core/boards.txt').read().split('\n'); isi = [l for l in b if l.startswith('menu.')]; var = set()
for p in PAPAN:
    k = [l for l in b if l.startswith(p + '.')]; assert k, 'papan tidak ada ' + p
    isi += [''] + k; var |= {l.split('=', 1)[1].strip() for l in k if re.match(re.escape(p) + r'\.(.*\.)?build\.variant=', l)}
open(A + '/boards.txt', 'w').write('\n'.join(isi) + '\n')
for v in os.listdir(A + '/variants'):
    if v not in var: shutil.rmtree(f'{A}/variants/{v}')
print('papan', len(PAPAN), 'varian', sorted(var))
# esptool dari Linux dasar (pip), bukan salinan 76 MB
os.makedirs(A + '/tools/esptool', exist_ok=True)
open(A + '/tools/esptool/esptool', 'w').write('#!/bin/sh\nexec python3 -m esptool "$@"\n'); os.chmod(A + '/tools/esptool/esptool', 0o755)

# ---- compiler ----
def compiler(nama, folder, d):
    os.makedirs(d + '/tools', exist_ok=True)
    sh('tar', '-xzf', ambil(nama), '-C', d + '/tools')
    t = f'{d}/tools/{folder}'; assert os.path.isdir(t), os.listdir(d + '/tools')
    rm(t + '/picolibc', t + '/share/info', t + '/share/man', t + '/share/locale', t + '/share/gdb', t + '/bin/*-lto-dump', t + '/bin/*-gprof', t + '/bin/*-gcov*', t + '/lib/gcc/*/*/plugin', t + '/libexec/gcc/*/*/install-tools', t + '/lib/gcc/*/*/install-tools')
    for f in glob.glob(t + '/libexec/gcc/*/*/*') + glob.glob(t + '/bin/*') + glob.glob(t + '/*/bin/*'):
        if os.path.isfile(f) and not os.path.islink(f): sp.run(['strip', f], stderr=sp.DEVNULL)
    return t
t = compiler('xtensa-esp-elf-gcc', 'xtensa-esp-elf', A)
rm(t + '/bin/xtensa-esp32s2-*', t + '/xtensa-esp-elf/lib/esp32s2', t + '/lib/gcc/xtensa-esp-elf/*/esp32s2')

# ---- pustaka per chip ----
z = zipfile.ZipFile(ambil('esp32-arduino-libs'))
def pustaka(chip, d):
    n = 0
    for i in z.infolist():
        q = i.filename.split('/', 1)
        if len(q) < 2 or not (q[1].startswith(chip + '/') or (chip == 'esp32' and q[1] and '/' not in q[1])) or i.is_dir(): continue
        o = f'{d}/tools/esp32-arduino-libs/{q[1]}'; os.makedirs(os.path.dirname(o), exist_ok=True)
        with z.open(i) as r, open(o, 'wb') as w: shutil.copyfileobj(r, w)
        n += 1
    assert n > 50, chip
pustaka('esp32', A)
S3 = akar('esp32s3'); pustaka('esp32s3', S3)
C3 = akar('esp32c3'); pustaka('esp32c3', C3)
t = compiler('riscv32-esp-elf-gcc', 'riscv32-esp-elf', C3)
# ESP32-C3 memakai rv32imc tanpa atomik, varian lain tidak dipakai
for base in glob.glob(t + '/riscv32-esp-elf/lib') + glob.glob(t + '/lib/gcc/riscv32-esp-elf/*'):
    for v in glob.glob(base + '/rv32*'):
        if not os.path.basename(v).startswith('rv32imc'): shutil.rmtree(v)

os.makedirs(out, exist_ok=True); daftar = []
repo = os.environ.get('GITHUB_REPOSITORY', 'mhyckaherviananda12/linux-tab')
for id_, nama, ket, butuh, folder in (
    ('esp32', 'ESP32', 'Core ' + CORE + ' dan compiler, untuk DevKit, NodeMCU-32S, ESP32-CAM, dan sejenisnya', '', ['opt/arduino/hardware/esp32']),
    ('esp32s3', 'ESP32-S3', 'Tambahan untuk papan ESP32-S3', 'esp32', [TUJUAN + '/tools/esp32-arduino-libs/esp32s3']),
    ('esp32c3', 'ESP32-C3', 'Tambahan untuk papan ESP32-C3 dan C3 Super Mini', 'esp32', [TUJUAN + '/tools/esp32-arduino-libs/esp32c3', TUJUAN + '/tools/riscv32-esp-elf'])):
    f = f'{out}/{id_}.tar.xz'
    sp.run(f"tar --numeric-owner --owner=0 --group=0 --sort=name -C '{W}/{id_}' -cf - . | xz -T0 -6 --block-size=16MiB > '{f}'", shell=True, check=True)
    besar = int(sp.check_output(['du', '-s', '--apparent-size', '-B1', f'{W}/{id_}']).split()[0])
    daftar.append(dict(id=id_, nama=nama, ket=ket, butuh=butuh, versi=f'{CORE}-{versi}', otomatis=id_ == 'esp32', folder=folder,
        url=f'https://github.com/{repo}/releases/download/paket-{versi}/{id_}.tar.xz', size=os.path.getsize(f),
        sha256=hashlib.sha256(open(f, 'rb').read()).hexdigest(), terpasang=besar))
json.dump(daftar, open(out + '/paket.json', 'w'), indent=1)
print(json.dumps(daftar, indent=1))
shutil.rmtree(W)
