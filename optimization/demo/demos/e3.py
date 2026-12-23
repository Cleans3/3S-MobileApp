import threading, time, uuid

import labkit
from labkit import LabError

ID = "e3"
TITLE = "Khóa bản ghi và mã chống xử lý trùng (idempotency key)"
SLIDES = "25"
NEEDS = ("docker",)

SCHEMA = [
    "CREATE TABLE items(id int PRIMARY KEY, stock int NOT NULL)",
    "CREATE TABLE orders(id int GENERATED ALWAYS AS IDENTITY PRIMARY KEY, buyer text NOT NULL)",
    "CREATE TABLE idempotency_keys(key uuid PRIMARY KEY, result text)",
    "INSERT INTO items VALUES (1, 1)",
]


# region:before
def place_order_before(db, buyer, key):
    db.run("BEGIN")
    stock = int(db.value("SELECT stock FROM items WHERE id = 1"))
    result = "hết hàng"
    if stock > 0:
        db.run("UPDATE items SET stock = stock - 1 WHERE id = 1")
        order = db.value("INSERT INTO orders(buyer) VALUES ($1) RETURNING id", buyer)
        result = f"đơn số {order}"
    db.run("COMMIT")
    return result
# endregion:before


# region:after
def place_order_after(db, buyer, key):
    db.run("BEGIN")
    if not db.value("INSERT INTO idempotency_keys(key) VALUES ($1) ON CONFLICT DO NOTHING RETURNING key", key):
        saved = db.value("SELECT result FROM idempotency_keys WHERE key = $1", key)
        db.run("COMMIT")
        return saved
    stock = int(db.value("SELECT stock FROM items WHERE id = 1 FOR UPDATE"))
    result = "hết hàng"
    if stock > 0:
        db.run("UPDATE items SET stock = stock - 1 WHERE id = 1")
        order = db.value("INSERT INTO orders(buyer) VALUES ($1) RETURNING id", buyer)
        result = f"đơn số {order}"
    db.run("UPDATE idempotency_keys SET result = $1 WHERE key = $2", result, key)
    db.run("COMMIT")
    return result
# endregion:after


class Timeline:
    def __init__(self):
        self.start, self.lines = time.perf_counter(), []

    def add(self, who, text):
        self.lines.append(f"{(time.perf_counter() - self.start) * 1000:7.1f} ms  {who}  {text}")


class Request(threading.Thread):
    """Một request đặt hàng chạy trên luồng và kết nối riêng. Dừng lại sau câu SQL chứa pause_after,
    chờ resume(), nhờ vậy thứ tự xen kẽ luôn giống nhau mà không cần sleep."""

    def __init__(self, handler, session, log, buyer, key, pause_after=None):
        super().__init__(daemon=True)
        self.args, self.session, self.log = (handler, buyer, key), session, log
        self.pause_after, self.paused, self.go = pause_after, threading.Event(), threading.Event()
        self.result = self.error = None
        self.start()

    def run(self, *sql):
        if sql:
            self._query(*sql)
            return
        handler, buyer, key = self.args
        try:
            self.result = handler(self, buyer, key)
            self.log.add(self.session.name, f"trả lời khách: {self.result}")
        except Exception as e:
            self.error = e
        self.paused.set()

    def value(self, sql, *params):
        rows = self._query(sql, *params)
        return rows[0] if rows else None

    def _query(self, sql, *params):
        name = self.session.name
        self.log.add(name, f"gửi   {sql}" + (f"   {list(params)}" if params else ""))
        rows = self.session.query(sql, *params)
        self.log.add(name, f"nhận  {' ; '.join(rows) or 'xong'}")
        if self.pause_after and self.pause_after in sql:
            self.paused.set()
            if not self.go.wait(60):
                raise LabError("Không ai cho request chạy tiếp")
        return rows

    def wait_paused(self):
        if not self.paused.wait(60) or self.error:
            raise self.error or LabError(f"Request {self.session.name} không tới điểm dừng")

    def resume(self):
        self.go.set()

    def finish(self):
        self.go.set()
        self.join(60)
        if self.error or self.is_alive():
            raise self.error or LabError(f"Request {self.session.name} không kết thúc")
        return self.result


WAITING = """SELECT pid, state, wait_event_type, wait_event, pg_blocking_pids(pid) AS blocked_by, left(query, 60)
FROM pg_stat_activity WHERE pid = $1 AND wait_event_type = 'Lock'"""
LOCKS = """SELECT pid, locktype, mode, granted, transactionid FROM pg_locks
WHERE pid IN ($1, $2) AND locktype IN ('transactionid', 'tuple') ORDER BY pid, locktype, granted DESC"""
ROW = "SELECT ctid, xmin, xmax, stock FROM items WHERE id = 1"


def wait_for_lock(monitor, pid):
    """Hỏi pg_stat_activity tới khi PostgreSQL báo phiên pid đang chờ khóa."""
    end = time.monotonic() + 30
    while time.monotonic() < end:
        rows = monitor.query(WAITING, pid)
        if rows:
            return rows
    raise LabError("Phiên B không chờ khóa như dự kiến")


def reset(m, stock):
    m.query("TRUNCATE orders, idempotency_keys RESTART IDENTITY")
    m.query("UPDATE items SET stock = $1 WHERE id = 1", stock)
    m.query("VACUUM FULL items")      # chép lại bảng để bản ghi bắt đầu từ vị trí (0,1)


def final(m):
    return [f"tồn kho = {m.query('SELECT stock FROM items WHERE id = 1')[0]}",
            f"số đơn  = {m.query('SELECT count(*) FROM orders')[0]}",
            *(f"đơn {r}" for r in m.query("SELECT id, buyer FROM orders ORDER BY id"))]


def last_item(m, a, b, after):
    """Hai khách mua món cuối cùng."""
    reset(m, 1)
    log, seen = Timeline(), {}
    handler = place_order_after if after else place_order_before
    read = "SELECT stock"
    seen["row0"] = m.query(ROW)[0]
    ra = Request(handler, a, log, "khách A", uuid.uuid4(), read)
    ra.wait_paused()
    seen["row_read"] = m.query(ROW)[0]
    rb = Request(handler, b, log, "khách B", uuid.uuid4(), read)
    if after:
        seen["wait"] = wait_for_lock(m, b.pid)
        seen["locks"] = m.query(LOCKS, a.pid, b.pid)
        log.add("*", "PostgreSQL báo B đang chờ khóa, cho A chạy tiếp")
    else:
        rb.wait_paused()
        log.add("*", "cả hai đã đọc xong, cho A chạy tiếp")
    seen["results"] = [ra.finish()]
    seen["results"].append(rb.finish())
    seen["row1"] = m.query(ROW)[0]
    return log.lines, seen, final(m)


def resend(m, a, b, after):
    """Một khách bấm mua một lần, app gửi lại cùng yêu cầu vì chưa nhận được trả lời."""
    reset(m, 5)
    log, key, wait = Timeline(), uuid.uuid4(), []
    if after:
        first = Request(place_order_after, a, log, "khách A", key, "INSERT INTO idempotency_keys")
        first.wait_paused()
        again = Request(place_order_after, b, log, "khách A", key)
        wait = wait_for_lock(m, b.pid)
        log.add("*", "bản gửi lại đang chờ bản đầu, cho bản đầu chạy tiếp")
        results = [first.finish(), again.finish(), Request(place_order_after, b, log, "khách A", key).finish()]
    else:
        results = [Request(place_order_before, s, log, "khách A", key).finish() for s in (a, b)]
    keys = m.query("SELECT key, result FROM idempotency_keys")
    return log.lines, results, wait, final(m), keys


def run(k):
    k.problem("""
        Kho còn đúng 1 món. Hai khách bấm mua cùng lúc, mỗi request chạy trên một kết nối PostgreSQL riêng.
        Sau đó là lỗi thứ hai: mạng chập chờn, app không nhận được trả lời nên gửi lại đúng yêu cầu đặt hàng đó.

        Transaction là một nhóm câu lệnh cùng thành công hoặc cùng bị hủy. Chỉ bọc các câu lệnh trong
        BEGIN và COMMIT thì chưa đủ để hai transaction không giẫm lên nhau.""")
    k.code(("demos/e3.py", "before"), ("demos/e3.py", "after"),
           "Hàm chạy thật ở dưới chính là mã này. db.run và db.value gửi câu SQL qua một tiến trình psql giữ mở sẵn.")

    with labkit.postgres() as session:
        m, a, b = session("M"), session("A"), session("B")
        for sql in SCHEMA:
            m.query(sql)
        version = m.query("SHOW server_version")[0]
        isolation = m.query("SHOW default_transaction_isolation")[0]
        log0, seen0, end0 = last_item(m, a, b, after=False)
        log1, seen1, end1 = last_item(m, a, b, after=True)
        relog0, re0, _, reend0, _ = resend(m, a, b, after=False)
        relog1, re1, rewait, reend1, keys = resend(m, a, b, after=True)

    k.evidence(f"Hai khách mua món cuối cùng. PostgreSQL {version}, mức cô lập mặc định: {isolation}. "
               f"A là backend pid {a.pid}, B là {b.pid}, * là chương trình điều phối.",
               log0 + end0, log1 + end1, f"docker exec -i {labkit.PG} psql -U postgres   (hai tiến trình, mỗi tiến trình một kết nối)")
    t_read = k.tag("A  gửi   SELECT stock", "T", 0)
    t_a = k.tag("A  nhận  1", "T", 0)
    t_b = k.tag("B  nhận  1", "T")
    t_upd = k.tag("B  gửi   UPDATE items", "T")
    t_end = k.tag("tồn kho =", "T")
    s_send = k.tag("B  gửi   SELECT stock", "S")
    s_commit = k.tag("A  gửi   COMMIT", "S")
    s_zero = k.tag("B  nhận  0", "S")

    k.evidence("PostgreSQL nhìn thấy gì trong lúc B đang chờ (hỏi từ kết nối thứ ba)", [],
               ["--- pid | state | wait_event_type | wait_event | blocked_by | query", *seen1["wait"],
                "--- pid | locktype | mode | granted | transactionid", *seen1["locks"]],
               "SELECT ... FROM pg_stat_activity;  SELECT ... FROM pg_locks;")
    s_wait = k.tag(f"{b.pid} | active", "S")
    s_notgranted = k.tag("ShareLock | f", "S")
    s_tuple = k.tag("| tuple |", "S")

    head = "--- ctid | xmin | xmax | stock"
    k.evidence("Các phiên bản của bản ghi. ctid là vị trí vật lý, xmin là transaction tạo ra phiên bản này, "
               "xmax là transaction đã khóa hoặc đã thay thế nó.",
               [head, seen0["row0"] + "   ban đầu", seen0["row_read"] + "   A vừa SELECT"],
               [head, seen1["row0"] + "   ban đầu", seen1["row_read"] + "   A vừa SELECT ... FOR UPDATE"], ROW, extra=True)
    t_nolock = k.tag("A vừa SELECT", "T")
    s_xmax = k.tag("A vừa SELECT ... FOR UPDATE", "S")
    k.evidence("Bản ghi đó sau khi cả hai transaction kết thúc",
               [head, seen0["row1"] + "   sau khi A và B xong"], [head, seen1["row1"] + "   sau khi A và B xong"], ROW, extra=True)
    s_new = k.tag("sau khi A và B xong", "S")

    k.evidence("App gửi lại cùng một yêu cầu (kho có 5 món, khách chỉ muốn mua 1)",
               relog0 + reend0, relog1 + reend1 + [f"{r}   (dòng trong bảng idempotency_keys)" for r in keys])
    t_two = k.tag("số đơn  =", "T")
    s_one = k.tag("số đơn  =", "S")
    s_conflict = k.tag("B  gửi   INSERT INTO idempotency_keys", "S", 1)
    s_saved = k.tag("B  gửi   SELECT result", "S", 0)
    s_key = k.tag("dòng trong bảng idempotency_keys", "S")
    k.evidence("Bản gửi lại chờ bản đầu ngay ở chỉ mục duy nhất của cột key", [], rewait, "SELECT ... FROM pg_stat_activity", extra=True)
    s_rewait = k.tag(f"{b.pid} | active", "S")

    lock_xid = seen1["row_read"].split(" | ")[2]
    waited_xid = next((l.split(" | ")[4] for l in seen1["locks"] if "ShareLock | f" in l), "không có")
    docs = "https://www.postgresql.org/docs/17/"
    k.internals([
        (f"Ở mức cô lập {isolation}, SELECT thường chỉ đọc phiên bản đã COMMIT gần nhất và không khóa bản ghi nào. "
         "A và B đều đọc được 1, đều quyết định bán.", [t_read, t_a, t_b, docs + "transaction-iso.html"]),
        ("UPDATE của B có khóa bản ghi, nhưng quá muộn vì quyết định đã xong. UPDATE đọc lại phiên bản A vừa ghi (0) "
         f"rồi trừ tiếp, nên {end0[0]}. Phép trừ không bị mất, cái sai là bán món không còn.", [t_upd, t_end]),
        (f"FOR UPDATE ghi số transaction của A ({lock_xid}) vào ô xmax trong phần đầu của chính bản ghi. Chỉ bản ghi "
         "này bị khóa, món khác vẫn bán được. Vì khóa ghi ngay trên bản ghi chứ không giữ trong bộ nhớ, PostgreSQL không giới "
         "hạn số bản ghi bị khóa cùng lúc.",
         [t_nolock, s_xmax, docs + "explicit-locking.html#LOCKING-ROWS"]),
        (f"B đọc tới bản ghi, thấy xmax = {lock_xid} chưa kết thúc. B xin khóa ShareLock trên transactionid {waited_xid} "
         "và chưa được cấp (granted = f). Đây là cách chờ một transaction kết thúc: transaction nào cũng tự giữ "
         "ExclusiveLock trên số của mình. Khóa tuple mà B đang giữ là chỗ đứng đầu hàng: khách thứ ba tới sẽ xếp sau B.",
         [s_send, s_wait, s_notgranted, s_tuple, docs + "view-pg-locks.html",
          "https://github.com/postgres/postgres/blob/REL_17_STABLE/src/backend/access/heap/README.tuplock"]),
        ("A COMMIT thì khóa trên số transaction của A được nhả, B được đánh thức, đi theo bản ghi tới phiên bản mới, "
         "kiểm tra lại điều kiện WHERE trên đó và nhận 0. B trả lời hết hàng.", [s_commit, s_zero, docs + "transaction-iso.html"]),
        ("UPDATE không sửa tại chỗ mà ghi một phiên bản mới ở ctid khác. xmin của phiên bản mới là số transaction của A. "
         f"xmax = {seen1['row1'].split(' | ')[2]} là dấu khóa FOR UPDATE của B, B đã xong nên dấu này không còn chặn ai.",
         [s_new, docs + "ddl-system-columns.html"]),
        ("Khóa bản ghi không chặn được yêu cầu gửi lại, vì khi đó hai request chạy lần lượt và kho vẫn còn hàng. "
         f"Bản cũ tạo {reend0[1].split()[-1]} đơn cho một lần bấm.", [t_two]),
        ("Cột key là khóa chính nên có chỉ mục duy nhất. INSERT thứ hai gặp key do transaction đầu ghi mà chưa COMMIT, "
         "nên phải chờ xem transaction đó thành công hay bị hủy.", [s_conflict, s_rewait, docs + "index-unique-checks.html"]),
        ("Bản đầu COMMIT, ON CONFLICT DO NOTHING không thêm dòng nào, và server đọc lại kết quả đã lưu để trả cho app. "
         "Key, đơn hàng và tồn kho nằm trong cùng một transaction nên không thể có đơn mà thiếu key.",
         [s_saved, s_key, s_one, docs + "sql-insert.html"]),
    ])

    k.check("TRƯỚC: cả hai khách đều đặt được món cuối cùng, kho âm",
            end0[0] == "tồn kho = -1" and end0[1].endswith("= 2"), f"{end0[0]}, {end0[1]}")
    k.check("SAU: đúng một đơn, người còn lại được báo hết hàng",
            end1[0] == "tồn kho = 0" and end1[1].endswith("= 1") and seen1["results"][1] == "hết hàng",
            f"{end1[0]}, {end1[1]}, B: {seen1['results'][1]}")
    k.check("B chờ đúng transaction ghi trong xmax của bản ghi", lock_xid == waited_xid != "0", f"{lock_xid} = {waited_xid}")
    k.check("PostgreSQL báo B bị A chặn", f"{{{a.pid}}}" in seen1["wait"][0], f"blocked_by = {{{a.pid}}}")
    k.check("TRƯỚC: gửi lại tạo hai đơn", re0[0] != re0[1] and reend0[1].endswith("= 2"), f"{re0}")
    k.check("SAU: gửi 3 lần cùng key vẫn một đơn và cùng một câu trả lời",
            len(set(re1)) == 1 and reend1[1].endswith("= 1"), f"{re1}")
    k.tradeoff("""
        Các request mua cùng một món phải xếp hàng, transaction giữ khóa càng lâu thì hàng chờ càng dài, nên không gọi mạng
        khi đang giữ khóa. Khóa nhiều món theo thứ tự khác nhau có thể gây deadlock (hai transaction chờ nhau mãi);
        cách tránh là luôn khóa theo thứ tự id.

        Với riêng việc trừ kho, câu UPDATE ... SET stock = stock - 1 WHERE id = 1 AND stock > 0 cũng đủ đúng mà không cần
        SELECT trước. FOR UPDATE hợp khi còn phải kiểm tra thêm ở giữa.

        Bảng key lớn dần nên phải xóa key cũ, ví dụ sau 48 giờ. App phải tạo key một lần cho mỗi lần bấm mua và giữ nguyên
        khi gửi lại. Bản demo chưa kiểm tra trường hợp cùng key mà nội dung yêu cầu khác nhau, server thật nên từ chối.

        Thứ tự xen kẽ ở đây do chương trình sắp đặt để lần nào cũng thấy lỗi. Ngoài thực tế lỗi chỉ xảy ra khi trùng thời điểm.""")
