import gzip, hashlib, json, os, random, socket, sqlite3, statistics, tempfile, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import labkit

ID = "d3"
TITLE = "HTTP cache kèm ETag và nén dữ liệu"
SLIDES = "22, 33"
NEEDS = ()

PRODUCTS = "SELECT id, name, category, price, stock FROM products ORDER BY id"


def to_json(rows):
    keys = ("id", "name", "category", "price", "stock")
    return json.dumps([dict(zip(keys, r)) for r in rows], ensure_ascii=False).encode()


# region:before
def home_before(db, request):
    body = to_json(db.execute(PRODUCTS).fetchall())
    return 200, {"Content-Type": "application/json; charset=utf-8"}, body
# endregion:before


# region:after
def home_after(db, request):
    version, = db.execute("SELECT version FROM catalog_version").fetchone()
    etag = f'W/"catalog-{version}"'
    headers = {"ETag": etag, "Cache-Control": "no-cache", "Vary": "Accept-Encoding"}
    if etag in [t.strip() for t in request.get("If-None-Match", "").split(",")]:
        return 304, headers, b""
    body = to_json(db.execute(PRODUCTS).fetchall())
    headers["Content-Type"] = "application/json; charset=utf-8"
    if "gzip" in request.get("Accept-Encoding", ""):
        body = gzip.compress(body, mtime=0)
        headers["Content-Encoding"] = "gzip"
    return 200, headers, body
# endregion:after


SCHEMA = """
CREATE TABLE products(id INTEGER PRIMARY KEY, name TEXT, category TEXT, price INTEGER, stock INTEGER);
CREATE TABLE catalog_version(version INTEGER);
INSERT INTO catalog_version VALUES (1);
"""
TRIGGERS = "".join(f"""
CREATE TRIGGER products_{e} AFTER {e} ON products BEGIN UPDATE catalog_version SET version = version + 1; END;"""
                   for e in ("insert", "update", "delete"))


def make_db(path):
    rnd = random.Random(20)
    kinds = [("Áo thun", "Thời trang"), ("Quần jean", "Thời trang"), ("Nồi cơm điện", "Gia dụng"),
             ("Đèn bàn", "Gia dụng"), ("Tai nghe", "Điện tử"), ("Sạc dự phòng", "Điện tử")]
    colors = ["đen", "trắng", "đỏ", "xanh navy", "xám"]
    db = sqlite3.connect(path)
    db.executescript(SCHEMA)
    for i in range(1, 301):
        kind, category = rnd.choice(kinds)
        db.execute("INSERT INTO products VALUES (?,?,?,?,?)",
                   (i, f"{kind} {rnd.choice(colors)} mẫu {rnd.randint(100, 999)}", category,
                    rnd.randint(50, 900) * 1000, rnd.randint(0, 200)))
    db.executescript(TRIGGERS)
    db.commit()
    db.close()


def serve(path, handler, work):
    """Server HTTP thật trên 127.0.0.1. Mỗi request ghi lại câu SQL đã chạy, số dòng đã đọc và thời gian CPU."""

    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        wbufsize = -1       # gom phần đầu và nội dung rồi gửi một lần

        def do_GET(self):
            db = sqlite3.connect(path)
            sql, rows = [], []
            db.set_trace_callback(sql.append)
            db.row_factory = lambda cursor, row: rows.append(1) or row
            start = time.thread_time_ns()
            status, headers, body = handler(db, self.headers)
            cpu = (time.thread_time_ns() - start) / 1e6
            db.close()
            work.append({"status": status, "sql": sql, "rows": len(rows), "cpu": cpu})
            self.send_response(status)
            for h in headers.items():
                self.send_header(*h)
            if status != 304:
                self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *_):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def fetch(server, **headers):
    """Gửi request bằng socket thô, trả về đúng các byte đã đi và đã về."""
    lines = ["GET /home HTTP/1.1", "Host: shop.example"] + [f"{h.replace('_', '-')}: {v}" for h, v in headers.items()]
    request = ("\r\n".join(lines) + "\r\n\r\n").encode()
    raw = b""
    with socket.create_connection(server.server_address, timeout=10) as s:
        s.sendall(request)
        while chunk := s.recv(65536):
            raw += chunk
    head, _, body = raw.partition(b"\r\n\r\n")
    fields = dict(l.split(": ", 1) for l in head.decode().split("\r\n")[1:])
    return {"request": request, "head": head, "body": body, "raw": raw, "fields": fields,
            "status": int(head.split()[1])}


def show(title, r, work):
    text = r["body"][:60].decode("utf-8", "replace") if "Content-Encoding" not in r["fields"] else r["body"][:16].hex(" ")
    return [f"--- {title}",
            *("> " + l for l in r["request"].decode().strip().split("\r\n")),
            *("< " + l for l in r["head"].decode().split("\r\n")),
            f"nội dung bắt đầu bằng: {text}" if r["body"] else "(không có nội dung)",
            f"byte trên đường truyền: gửi {len(r['request'])}, nhận {len(r['raw'])} = "
            f"{len(r['head']) + 4} phần đầu + {len(r['body'])} nội dung",
            f"server: {len(work['sql'])} câu SQL, đọc {work['rows']} dòng",
            *(f"server SQL: {s}" for s in work["sql"])]


def run(k):
    k.problem("""
        Mỗi lần mở app, trang chủ tải lại danh sách sản phẩm dù phần lớn thời gian dữ liệu không đổi.
        Demo dựng một server HTTP thật ở 127.0.0.1 và in đúng những byte đi qua socket.
        ETag là nhãn phiên bản do server gắn cho dữ liệu. gzip là cách nén không mất dữ liệu.""")
    k.code(("demos/d3.py", "before"), ("demos/d3.py", "after"),
           "Số phiên bản không do hàm này tăng mà do trigger trong database, xem phần bằng chứng. "
           "Trigger là đoạn SQL database tự chạy mỗi khi bảng bị thêm, sửa hoặc xóa dòng.")

    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
        path = os.path.join(tmp, "shop.db")
        make_db(path)
        work0, work1 = [], []
        old, new = serve(path, home_before, work0), serve(path, home_after, work1)
        try:
            b1, b2 = fetch(old), fetch(old)
            shown0 = show("mở app lần 1", b1, work0[0]) + show("mở app lần 2, dữ liệu chưa đổi", b2, work0[1])

            plain = fetch(new)
            first = fetch(new, Accept_Encoding="gzip")
            etag = first["fields"]["ETag"]
            second = fetch(new, Accept_Encoding="gzip", If_None_Match=etag)
            db = sqlite3.connect(path)
            db.execute("UPDATE products SET price = price - 10000 WHERE id = 1")
            db.commit()
            triggers = [sql for sql, in db.execute("SELECT sql FROM sqlite_master WHERE type = 'trigger'")]
            db.close()
            third = fetch(new, Accept_Encoding="gzip", If_None_Match=etag)
            shown1 = (show("client không khai báo gzip", plain, work1[0]) + show("mở app lần 1", first, work1[1])
                      + show("mở app lần 2, dữ liệu chưa đổi", second, work1[2])
                      + ["(server chạy: UPDATE products SET price = price - 10000 WHERE id = 1)"]
                      + show("mở app lần 3, giá vừa đổi", third, work1[3]))
            now = third["fields"]["ETag"]

            cases = [("200 đầy đủ (trước)", old, work0, {}),
                     ("200 gzip (sau), lần đầu, giá mới", new, work1, {"Accept_Encoding": "gzip"}),
                     ("304 (sau)", new, work1, {"Accept_Encoding": "gzip", "If_None_Match": now})]
            cpu, size = {c[0]: [] for c in cases}, {}
            for _ in range(21):
                for name, server, work, headers in cases:
                    size[name] = fetch(server, **headers)
                    cpu[name].append(work[-1]["cpu"])
        finally:
            for server in (old, new):
                server.shutdown()
                server.server_close()

    k.evidence("Request (dấu >) và response (dấu <) đọc thẳng từ socket", shown0, shown1,
               f"GET http://127.0.0.1:{new.server_address[1]}/home")
    tags = list(k.tags)

    def nth(text, n, side):
        return [t for t in tags if t.startswith(side) and text in k.tags[t]][n]

    k.evidence("Trigger đang nằm trong database", [], triggers, "SELECT sql FROM sqlite_master WHERE type = 'trigger'")
    body = plain["body"]
    unzipped = gzip.decompress(first["body"])
    name_key = '"category": '.encode()
    random_bytes = random.Random(1).randbytes(len(body))
    k.evidence("Vì sao gzip nén được", [],
               [f"JSON gốc: {len(body)} byte; chuỗi {name_key.decode()} lặp {body.count(name_key)} lần, "
                f"riêng nó chiếm {body.count(name_key) * len(name_key)} byte",
                f"sau gzip: {len(first['body'])} byte = {len(first['body']) / len(body):.1%} bản gốc",
                f"cùng số byte nhưng ngẫu nhiên: gzip ra {len(gzip.compress(random_bytes))} byte",
                f"nén bản đã nén thêm lần nữa: {len(gzip.compress(first['body']))} byte",
                f"SHA-256 bản không nén:      {hashlib.sha256(body).hexdigest()[:32]}",
                f"SHA-256 sau khi giải nén:   {hashlib.sha256(unzipped).hexdigest()[:32]}"], extra=True)
    k.table([[n, len(size[n]["request"]), len(size[n]["raw"]), len(size[n]["body"]),
              f"{statistics.median(cpu[n]):.2f}", f"{min(cpu[n]):.2f}-{max(cpu[n]):.2f}"] for n in cpu],
            ["kiểu trả lời", "byte gửi", "byte nhận", "byte nội dung", "CPU server ms (trung vị)", "nhỏ nhất-lớn nhất"])
    k.print(f"  21 lượt xen kẽ trên {labkit.machine()}. CPU gồm truy vấn, đóng gói JSON và nén.")
    k.print("  Bảng đo sau khi đổi giá, nên số byte nén có thể lệch vài byte so với lần 1 ở trên.")

    rfc = "https://www.rfc-editor.org/rfc/"
    k.internals([
        (f"Bản cũ không có nhãn, server không có cách nào biết app đã giữ dữ liệu, nên lần 2 vẫn đọc {work0[1]['rows']} dòng "
         f"và gửi lại đủ {len(b2['body'])} byte.", [nth("server:", 1, "T"), nth("byte trên", 1, "T")]),
        (f"Lần 1 server đọc số phiên bản và gửi kèm ETag {etag}. Cache-Control: no-cache không có nghĩa là cấm lưu, "
         "mà là được lưu nhưng phải hỏi lại server trước khi dùng.",
         [nth("< ETag", 1, "S"), nth("< Cache-Control", 1, "S"), rfc + "rfc9111#section-5.2.2.4"]),
        ("Lần 2 app gửi lại nhãn trong If-None-Match. Server so hai nhãn, thấy khớp thì trả 304 và dừng. "
         "304 theo chuẩn không có nội dung, app dùng bản đã lưu.",
         [nth("> If-None-Match", 0, "S"), nth("< HTTP/1.1 304", 0, "S"), nth("không có nội dung", 0, "S"), rfc + "rfc9110#section-15.4.5"]),
        (f"304 rẻ vì server chỉ đọc {work1[2]['rows']} dòng để lấy số phiên bản, không đọc bảng products và không tạo JSON. "
         "Nếu tính ETag bằng cách băm toàn bộ nội dung thì chỉ tiết kiệm được đường truyền, server vẫn làm đủ việc.",
         [nth("server:", 2, "S"), nth("server SQL:", 4, "S")]),
        (f"Giá đổi thì trigger tăng số phiên bản, nhãn thành {now}. Nhãn cũ không còn khớp nên app nhận 200 với dữ liệu mới.",
         [nth("(server chạy", 0, "S"), k.tag("AFTER update"), nth("< ETag", 3, "S"), nth("< HTTP/1.1 200", 2, "S")]),
        ("gzip dùng thuật toán DEFLATE: chuỗi đã gặp trong 32 KB gần nhất được thay bằng cặp (lùi lại bao xa, dài bao nhiêu), "
         "sau đó ký hiệu hay gặp được mã hóa bằng ít bit hơn (mã Huffman). JSON lặp tên trường ở mọi sản phẩm nên nén tốt, "
         "dữ liệu ngẫu nhiên thì không.", [k.tag("lặp"), k.tag("sau gzip"), k.tag("ngẫu nhiên"), rfc + "rfc1951"]),
        ("Hai byte đầu 1f 8b là dấu nhận biết của gzip. App chỉ nhận bản nén khi tự khai Accept-Encoding: gzip, "
         "và giải nén ra đúng từng byte như bản gốc. Nén một dữ liệu đã nén (ảnh JPEG chẳng hạn) thì không lợi gì.",
         [nth("bắt đầu bằng: 1f 8b", 0, "S"), k.tag("sau khi giải nén"), k.tag("thêm lần nữa"), rfc + "rfc1952"]),
        ("W/ ở đầu nhãn nghĩa là nhãn yếu: hai bản cùng nội dung dù khác từng byte (nén và không nén) vẫn dùng chung nhãn. "
         "Vary báo cho cache trung gian giữ riêng bản nén và bản không nén.",
         [nth("< ETag", 0, "S"), nth("< ETag", 1, "S"), nth("< Vary", 1, "S"), k.tag("sau khi giải nén"),
          rfc + "rfc9110#section-8.8.1"]),
    ])

    k.check("TRƯỚC: hai lần mở app nhận nội dung giống hệt nhau, tải lại toàn bộ", b1["body"] == b2["body"] and b2["status"] == 200,
            f"{len(b2['body'])} byte mỗi lần")
    k.check("SAU: dữ liệu chưa đổi thì 304 và 0 byte nội dung", second["status"] == 304 and not second["body"],
            f"nhận {len(second['raw'])} byte phần đầu")
    k.check("304 không đọc bảng products", not any("FROM products" in s for s in work1[2]["sql"]), f"{work1[2]['rows']} dòng")
    k.check("Giải nén gzip ra đúng bản gốc", unzipped == body == b1["body"])
    k.check("gzip nhỏ hơn bản gốc", len(first["body"]) < len(body), f"{len(body)} còn {len(first['body'])} byte")
    k.check("Giá đổi thì nhãn đổi, app nhận dữ liệu mới",
            now != etag and third["status"] == 200 and gzip.decompress(third["body"]) != body, f"{etag} thành {now}")
    k.tradeoff("""
        Nhãn không đổi khi dữ liệu đổi thì app giữ mãi giá cũ. Vì vậy số phiên bản do trigger trong database tăng, không
        trông vào việc lập trình viên nhớ tăng. Server đọc số phiên bản trước rồi mới đọc sản phẩm: nếu giá đổi đúng lúc ở giữa,
        app chỉ tải thừa một lần chứ không giữ dữ liệu cũ dưới nhãn mới.

        304 vẫn tốn một lượt đi về, nên mạng chậm thì vẫn phải chờ. gzip đổi CPU lấy đường truyền, xem cột CPU trong bảng.
        Đo trên 127.0.0.1 nên chỉ số byte và việc server làm là có ý nghĩa, không suy ra thời gian trên mạng 4G.

        Mỗi thay đổi nhỏ làm cả danh sách phải tải lại. Danh sách rất lớn thì nên chia trang, mỗi trang một nhãn.""")
