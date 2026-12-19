"""Bantuan uiautomator: cari elemen layar dan ketuk."""
import re, subprocess, sys, time, xml.etree.ElementTree as ET

def dump():
    for _ in range(3):
        subprocess.run(['adb', 'shell', 'uiautomator', 'dump', '/sdcard/ui.xml'], capture_output=True)
        r = subprocess.run(['adb', 'exec-out', 'cat', '/sdcard/ui.xml'], capture_output=True)
        try:
            return ET.fromstring(r.stdout)
        except Exception:
            time.sleep(1)
    return None

def find(pattern, attr_list=('text', 'content-desc', 'resource-id', 'class')):
    root = dump()
    if root is None:
        return None
    rx = re.compile(pattern)
    for n in root.iter('node'):
        for a in attr_list:
            if rx.search(n.get(a, '') or ''):
                b = re.findall(r'\d+', n.get('bounds', ''))
                if len(b) == 4:
                    x1, y1, x2, y2 = map(int, b)
                    return ((x1 + x2) // 2, (y1 + y2) // 2, x1, y1, x2, y2)
    return None

def tap(pattern, attrs=('text', 'content-desc', 'resource-id')):
    for _ in range(6):
        f = find(pattern, attrs)
        if f:
            subprocess.run(['adb', 'shell', 'input', 'tap', str(f[0]), str(f[1])])
            return True
        time.sleep(1.5)
    return False

if __name__ == '__main__':
    cmd = sys.argv[1]
    if cmd == 'tap':
        ok = tap(sys.argv[2])
        print('TAP', sys.argv[2], 'OK' if ok else 'TIDAK KETEMU')
        sys.exit(0 if ok else 1)
    if cmd == 'has':
        f = find(sys.argv[2])
        print('ADA' if f else 'TIDAK ADA')
        sys.exit(0 if f else 1)
    if cmd == 'bounds':
        f = find(sys.argv[2], ('class', 'resource-id'))
        print(' '.join(map(str, f[2:])) if f else '0 0 0 0')
    if cmd == 'texts':
        root = dump()
        if root is not None:
            print(' | '.join(sorted({(n.get('text') or n.get('content-desc') or '') for n in root.iter('node')} - {''}))[:3000])
