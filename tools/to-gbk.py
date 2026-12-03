# -*- coding: utf-8 -*-
"""把仓库里的 .cmd / .bat 统一成 GBK（CP936）编码。

为什么需要它
------------
中文 Windows 的 cmd.exe 按**系统 ANSI 代码页**（zh-CN = CP936/GBK）解析批处理文件。
UTF-8 的中文注释会被按 GBK 逐字节解释 —— 轻则乱码，重则**从中间截断**，
把注释的后半段当成命令**真的执行**。

2026-10-14 实测（同一个含中文注释 + echo 的脚本，四种写法对照）：

    UTF-8 无 BOM          乱码 + 3 处"不是内部或外部命令"
    UTF-8 + chcp 65001    中文可读，但仍 2 处被截断
    UTF-8 带 BOM          BOM 成乱码前缀，连 @echo off 都失效（最糟）
    GBK                   0 处报错   ← 唯一可用

用法
----
    python tools/to-gbk.py --check      # 只检查（守卫/CI 用；有非 GBK 则 exit 1）
    python tools/to-gbk.py <文件...>     # 就地转换指定文件
    python tools/to-gbk.py --all        # 转换仓库里所有非 GBK 的 .cmd / .bat

转换后 **GitHub 网页会显示乱码**，这是预期行为 —— 文件头已用 ASCII 注释说明。
不要"好心"把它转回 UTF-8。
"""
import os
import sys

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EXTS = ('.cmd', '.bat')
SKIP_DIRS = {'.git', 'node_modules', 'target', 'dist', '_refs', 'var', '.workbuddy'}


def classify(data):
    """返回 ascii / gbk / utf8 / unknown"""
    if all(b < 0x80 for b in data):
        return 'ascii'                       # 纯 ASCII：两种编码都对，不用动
    try:
        data.decode('utf-8')
        utf8_ok = True
    except UnicodeDecodeError:
        utf8_ok = False
    try:
        data.decode('gbk')
        gbk_ok = True
    except UnicodeDecodeError:
        gbk_ok = False
    if gbk_ok and not utf8_ok:
        return 'gbk'
    if utf8_ok:
        return 'utf8'
    return 'unknown'


def find_all():
    out = []
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for fn in filenames:
            if fn.lower().endswith(EXTS):
                out.append(os.path.join(dirpath, fn))
    return sorted(out)


def rel(p):
    return os.path.relpath(p, ROOT).replace('\\', '/')


def convert(path):
    data = open(path, 'rb').read()
    kind = classify(data)
    if kind in ('ascii', 'gbk'):
        return kind, 0
    if kind != 'utf8':
        print('  [SKIP] %s —— 既不是合法 UTF-8 也不是合法 GBK，请手工处理' % rel(path))
        return kind, -1
    text = data.decode('utf-8')
    # 统一成 CRLF（.gitattributes 要求 *.cmd / *.bat 为 crlf）
    text = text.replace('\r\n', '\n').replace('\n', '\r\n')
    out = text.encode('gbk')
    open(path, 'wb').write(out)
    return 'converted', len(out)


def main():
    args = sys.argv[1:]

    if args and args[0] == '--check':
        bad = []
        for p in find_all():
            kind = classify(open(p, 'rb').read())
            mark = {'ascii': 'ok  ', 'gbk': 'ok  ', 'utf8': 'BAD ', 'unknown': 'FAIL'}.get(kind, 'FAIL')
            print('  [%s] %-8s %s' % (mark, kind, rel(p)))
            if kind in ('utf8', 'unknown'):
                bad.append(p)
        print()
        if bad:
            print('结论: FAIL —— %d 个批处理文件不是 GBK 编码。' % len(bad))
            print('      cmd.exe 在中文 Windows 上会把它们的中文注释截断、并当命令执行。')
            print('      修： python tools/to-gbk.py %s' % ' '.join(rel(p) for p in bad))
            return 1
        print('结论: PASS —— 全部批处理文件都是 GBK 或纯 ASCII。')
        return 0

    if args and args[0] == '--all':
        targets = [p for p in find_all() if classify(open(p, 'rb').read()) != 'gbk']
    elif args:
        targets = [os.path.abspath(a) for a in args]
    else:
        print(__doc__)
        return 0

    rc = 0
    for p in targets:
        if not os.path.exists(p):
            print('  [MISS] %s' % p)
            rc = 1
            continue
        kind, size = convert(p)
        if kind == 'converted':
            print('  [OK] %s -> GBK, %d bytes' % (rel(p), size))
        elif kind in ('ascii', 'gbk'):
            print('  [--] %s 已经是 %s，未改动' % (rel(p), kind))
        else:
            rc = 1
    return rc


if __name__ == '__main__':
    sys.exit(main())
