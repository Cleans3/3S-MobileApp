"""Serves optimization/ui-ux on http://127.0.0.1:8125 with Range requests (a browser needs them to seek in an mp4), for the clip sheets and
the comparison page:  python serve_clips.py   then open /tools/clip_sheet.html?src=/report/video/<window>/<build>/<clip>.mp4"""
import http.server
import os
import re
import sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))


class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k):
        super().__init__(*a, directory=ROOT, **k)

    def log_message(self, *a):
        pass

    def end_headers(self):
        self.send_header('Cache-Control', 'no-store')
        super().end_headers()

    def send_head(self):
        p = self.translate_path(self.path)
        rng = self.headers.get('Range')
        if not rng or not os.path.isfile(p):
            return super().send_head()
        m = re.match(r'bytes=(\d*)-(\d*)', rng)
        size = os.path.getsize(p)
        a = int(m.group(1) or 0)
        b = min(int(m.group(2)) if m.group(2) else size - 1, size - 1)
        self.send_response(206)
        self.send_header('Content-Type', self.guess_type(p))
        self.send_header('Accept-Ranges', 'bytes')
        self.send_header('Content-Range', 'bytes %d-%d/%d' % (a, b, size))
        self.send_header('Content-Length', str(b - a + 1))
        self.end_headers()
        f = open(p, 'rb')
        f.seek(a)
        self._left = b - a + 1
        return f

    def copyfile(self, src, dst):
        left = getattr(self, '_left', None)
        if left is None:
            return super().copyfile(src, dst)
        while left > 0:
            data = src.read(min(65536, left))
            if not data:
                break
            dst.write(data)
            left -= len(data)
        self._left = None


if __name__ == '__main__':
    http.server.ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1]) if len(sys.argv) > 1 else 8125), Handler).serve_forever()
