import contextlib, os, random, re, sqlite3, statistics, tempfile, time, unicodedata

import labkit
from labkit import LabError

ID = "d1"
TITLE = "Chỉ mục full-text để tìm nhanh trong 100.000 sản phẩm"
SLIDES = "20, 33, 34"
NEEDS = ("docker",)

N = 100_000
TYPED = "áo đen"
PG_TERM = "khoac den"       # từ khóa đủ dài để có trigram


def fold(text):
    """Bỏ dấu và viết thường. NFD tách dấu ra thành ký tự riêng để xóa, còn đ là một chữ cái riêng nên phải đổi tay."""
    text = unicodedata.normalize("NFD", text.lower().replace("đ", "d"))
    return "".join(c for c in text if not unicodedata.combining(c))


def num(n):
    """Viết số nguyên theo kiểu Việt Nam: 100.000."""
    return f"{n:,}".replace(",", ".")


# region:before
def search_before(db, typed):
    words = re.findall(r"\w+", fold(typed))
    where = " AND ".join("folded LIKE ?" for _ in words)
    return db.execute(f"SELECT id, name FROM products WHERE {where} ORDER BY id",
                      [f"%{w}%" for w in words]).fetchall()
# endregion:before


# region:after
CREATE_INDEX = """
CREATE VIRTUAL TABLE products_fts USING fts4(content="products", folded, tokenize=unicode61);
INSERT INTO products_fts(docid, folded) SELECT id, folded FROM products;
INSERT INTO products_fts(products_fts) VALUES ('optimize');
"""


def search_after(db, typed):
    words = re.findall(r"\w+", fold(typed))
    return db.execute("SELECT id, name FROM products_fts JOIN products ON id = docid "
                      "WHERE products_fts MATCH ? ORDER BY docid", [" ".join(words)]).fetchall()
# endregion:after


def make_names():
    rnd = random.Random(2026)
    kinds = ["Áo thun", "Áo khoác", "Áo sơ mi", "Quần jean", "Quần denim", "Váy", "Giày thể thao", "Bao da",
             "Ba lô", "Đèn bàn", "Đèn ngủ", "Chảo chống dính", "Nồi cơm điện", "Tai nghe", "Sạc dự phòng"]
    traits = ["nam", "nữ", "trẻ em", "tay dài", "chống nước", "cao cấp", "mỏng nhẹ", "giá rẻ"]
    colors = ["đen", "trắng", "đỏ", "xanh navy", "xám", "be", "nâu", "hồng"]
    return [f"{rnd.choice(kinds)} {rnd.choice(colors)} {rnd.choice(traits)} mẫu {rnd.randint(1, 9999)}"
            if rnd.random() < 0.5 else
            f"{rnd.choice(kinds)} {rnd.choice(traits)} {rnd.choice(colors)} mẫu {rnd.randint(1, 9999)}"
            for _ in range(N)]


# ---------- đọc thẳng cấu trúc của chỉ mục FTS4 trong tệp database ----------

def varint(b, i):
    """Số nguyên độ dài thay đổi: mỗi byte chứa 7 bit, bit cao nhất bằng 1 nghĩa là còn byte tiếp."""
    value = shift = 0
    while True:
        value |= (b[i] & 0x7F) << shift
        shift += 7
        i += 1
        if b[i - 1] < 0x80:
            return value, i


def read_postings(db, term):
    """Đi từ gốc cây B xuống lá để lấy danh sách docid của một từ. Trả về (đường đi, byte thô, docid)."""
    segments = db.execute("SELECT start_block, root FROM products_fts_segdir").fetchall()
    if len(segments) != 1:
        raise LabError(f"Sau optimize phải còn 1 segment, đang có {len(segments)}")
    block, node = "gốc", segments[0][1]
    want, path = term.encode(), []
    while True:
        height, i = varint(node, 0)
        path.append((block, height, len(node)))
        child = None
        if height:
            child, i = varint(node, i)
        word, first = b"", True
        while i < len(node):
            shared = 0
            if not first:       # từ sau chỉ ghi phần khác với từ đứng trước
                shared, i = varint(node, i)
            size, i = varint(node, i)
            word, i, first = word[:shared] + node[i:i + size], i + size, False
            if height:
                if word > want:
                    break
                child += 1
            else:
                size, i = varint(node, i)
                if word == want:
                    raw = node[i:i + size]
                    return path, raw, decode(raw)
                i += size
        if not height:
            return path, b"", []
        block = child
        node, = db.execute("SELECT block FROM products_fts_segments WHERE blockid = ?", [block]).fetchone()


def decode(raw):
    """docid ghi dưới dạng hiệu với docid trước, sau đó là vị trí của từ trong tên, số 0 kết thúc."""
    ids, i, doc = [], 0, 0
    while i < len(raw):
        delta, i = varint(raw, i)
        doc += delta
        ids.append(doc)
        while True:
            position, i = varint(raw, i)
            if position == 0:
                break
    return ids


def intersect(a, b):
    """Phần chung của hai danh sách đã sắp xếp: mỗi bước bỏ số nhỏ hơn, không bao giờ lùi lại."""
    i = j = steps = 0
    common = []
    while i < len(a) and j < len(b):
        steps += 1
        if a[i] == b[j]:
            common.append(a[i])
            i, j = i + 1, j + 1
        elif a[i] < b[j]:
            i += 1
        else:
            j += 1
    return common, steps


# ---------- đo ----------

def traced(db, search):
    """Lấy lại câu SQL (đã điền tham số) mà hàm tìm kiếm thật sự gửi xuống SQLite."""
    seen = []
    db.set_trace_callback(seen.append)
    rows = search(db, TYPED)
    db.set_trace_callback(None)
    return next(s for s in seen if s.startswith("SELECT id")), rows


def vm_steps(db, search):
    """Đếm lệnh máy ảo SQLite: progress handler được gọi sau mỗi 1 lệnh."""
    steps = 0

    def tick():
        nonlocal steps
        steps += 1
    db.set_progress_handler(tick, 1)
    search(db, TYPED)
    db.set_progress_handler(None, 0)
    return steps


def bytecode(db, sql):
    """Các lệnh máy ảo nằm trong vòng lặp (từ đích nhảy của lệnh Next tới chính lệnh đó)."""
    ops = db.execute("EXPLAIN " + sql).fetchall()
    end = next(i for i, o in enumerate(ops) if o[1] in ("Next", "VNext"))
    return [f"{o[0]:>3} {o[1]:<12} p1={o[2]} p2={o[3]} p3={o[4]} {o[5] or ''}".rstrip()
            for o in ops[ops[end][3] - 1:end + 1]]


def plan(db, sql):
    return [r[3] for r in db.execute("EXPLAIN QUERY PLAN " + sql)]


def milliseconds(actions, rounds=9):
    """Chạy xen kẽ các hàm, trả về danh sách thời gian của từng hàm."""
    took = {name: [] for name in actions}
    for _ in range(rounds):
        for name, action in actions.items():
            start = time.perf_counter()
            action()
            took[name].append((time.perf_counter() - start) * 1000)
    return took


def spread(values):
    return f"{statistics.median(values):.3f}", f"{min(values):.3f}-{max(values):.3f}"


def run(k):
    k.problem(f"""
        Ô tìm kiếm trong danh mục {num(N)} sản phẩm, người dùng gõ "{TYPED}". LIKE '%den%' bắt database đọc từng dòng.
        Chỉ mục đảo (inverted index) lập sẵn cho mỗi từ một danh sách số thứ tự các dòng chứa từ đó.

        Phần 1 tìm trên máy bằng SQLite FTS4. Phần 2 tìm trên server bằng PostgreSQL pg_trgm. Tên sản phẩm được sinh
        ngẫu nhiên với seed cố định nên lần chạy nào cũng cùng dữ liệu.""")
    k.code(("demos/d1.py", "before"), ("demos/d1.py", "after"),
           'Hàm fold() bỏ dấu cả tên sản phẩm lẫn từ khóa. Lệnh optimize gộp các mảnh chỉ mục thành một.')
    names = make_names()
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp, \
            contextlib.closing(sqlite3.connect(os.path.join(tmp, "shop.db"))) as db:
        claims, checks = sqlite_part(k, db, names)
    more_claims, more_checks = postgres_part(k, names)
    k.internals(claims + more_claims)
    for c in checks + more_checks:
        k.check(*c)
    k.tradeoff("""
        Chỉ mục tốn thêm dung lượng và làm việc ghi chậm hơn, xem các bảng trong bản đầy đủ. Với content="products" thì chỉ mục không
        tự cập nhật: phải có trigger hoặc mã ứng dụng sửa chỉ mục mỗi khi sửa sản phẩm, quên là kết quả tìm sai.

        FTS tìm theo từ hoặc đầu từ, không tìm được chuỗi nằm giữa một từ. pg_trgm tìm được chuỗi nằm giữa, nhưng từ khóa
        dưới 3 ký tự thì không nhanh hơn. Bỏ dấu làm "đen" và "đèn" thành một, nên cả hai cách đều trả về cả đèn bàn khi tìm
        màu đen; muốn đúng hơn thì xếp các tên khớp cả dấu lên trước.

        Dữ liệu sinh ngẫu nhiên có ít từ khác nhau và mỗi từ phổ biến nằm ở rất nhiều dòng, nên mức chênh lệch về thời gian
        không giống danh mục thật. Đo trên máy tính, không phải điện thoại.""")


def sqlite_part(k, db, names):
    db.execute("CREATE TABLE products(id INTEGER PRIMARY KEY, name TEXT NOT NULL, folded TEXT NOT NULL)")
    start = time.perf_counter()
    db.executemany("INSERT INTO products(name, folded) VALUES (?, ?)", [(n, fold(n)) for n in names])
    db.commit()
    load = time.perf_counter() - start
    page = db.execute("PRAGMA page_size").fetchone()[0]
    pages0 = db.execute("PRAGMA page_count").fetchone()[0]
    start = time.perf_counter()
    db.executescript(CREATE_INDEX)
    build = time.perf_counter() - start
    pages1 = db.execute("PRAGMA page_count").fetchone()[0]

    # Bỏ dấu
    db.execute("CREATE VIRTUAL TABLE temp.tok USING fts3tokenize('unicode61')")
    db.execute("CREATE VIRTUAL TABLE temp.tok2 USING fts3tokenize('unicode61', 'remove_diacritics=2')")
    split = lambda text, table="tok": " ".join(
        r[0] for r in db.execute(f"SELECT token FROM temp.{table} WHERE input = ?", [text]))
    sample = next(n for n in names if n.startswith("Áo") and "đen" in n)
    k.evidence("SQLite tách từ và bỏ dấu thế nào", [f"tên gốc: {sample}", f"unicode61 tự tách: {split(sample)}",
                f"unicode61 với remove_diacritics=2: {split(sample, 'tok2')}"],
               [f"sau fold(): {fold(sample)}", f"unicode61 tách: {split(fold(sample))}"],
               "SELECT token FROM tok WHERE input = '...'   (tok là bảng ảo fts3tokenize('unicode61'))", extra=True)
    t_token, t_token2, s_token = k.tag("unicode61 tự tách"), k.tag("remove_diacritics=2"), k.tag("unicode61 tách", "S")

    # Kế hoạch và mã máy ảo
    sql0, rows0 = traced(db, search_before)
    sql1, rows1 = traced(db, search_after)
    plan0, plan1 = plan(db, sql0), plan(db, sql1)
    with contextlib.closing(sqlite3.connect(":memory:")) as empty:     # chỉ hỏi kế hoạch, không cần dữ liệu
        empty.execute("CREATE TABLE products(id INTEGER PRIMARY KEY, name TEXT NOT NULL, folded TEXT NOT NULL)")
        empty.execute("CREATE INDEX products_folded ON products(folded)")
        plan_like = plan(empty, sql0)[0]
        plan_equal = plan(empty, "SELECT id, name FROM products WHERE folded = 'ao den'")[0]
    k.evidence("Câu SQL thật và kế hoạch chạy",
               [sql0, *plan0, f"nếu có chỉ mục thường trên cột folded, vẫn câu đó: {plan_like}",
                f"cùng chỉ mục thường, WHERE folded = 'ao den': {plan_equal}"],
               [sql1, *plan1], "EXPLAIN QUERY PLAN <câu SQL>")
    t_scan, s_plan = k.tag("SCAN products", "T", 0), k.tag("VIRTUAL TABLE INDEX", "S")
    t_like, t_equal = k.tag("vẫn câu đó"), k.tag("cùng chỉ mục thường")
    code0, code1 = bytecode(db, sql0), bytecode(db, sql1)
    steps0, steps1 = vm_steps(db, search_before), vm_steps(db, search_after)
    k.evidence("Vòng lặp trong mã máy ảo SQLite và số lệnh đã chạy",
               [*code0, f"số lệnh máy ảo đã chạy: {num(steps0)}; kết quả: {num(len(rows0))} dòng"],
               [*code1, f"số lệnh máy ảo đã chạy: {num(steps1)}; kết quả: {num(len(rows1))} dòng"],
               "EXPLAIN <câu SQL>;  set_progress_handler(đếm, 1)", extra=True)
    t_loop, t_steps = k.tag("Next", "T"), k.tag("số lệnh máy ảo", "T")
    s_loop, s_steps = k.tag("VNext", "S"), k.tag("số lệnh máy ảo", "S")

    # Chỉ mục đảo
    words = re.findall(r"\w+", fold(TYPED))
    db.execute("CREATE VIRTUAL TABLE temp.terms USING fts4aux(main, products_fts)")
    counts = dict(db.execute("SELECT term, documents FROM temp.terms WHERE col = '*'"))
    rare = min((t for t, c in counts.items() if len(t) == 4 and t.isdigit() and c == 6))
    found = {w: read_postings(db, w) for w in (*words, rare)}
    lines = [f"số từ khác nhau trong chỉ mục: {num(len(counts))}"]
    raw_lines = []
    for w, (path, raw, ids) in found.items():
        out = raw_lines if w == rare else lines
        out.append(f"từ '{w}': fts4aux báo {num(counts[w])} dòng; danh sách trong chỉ mục dài {num(len(raw))} byte; "
                     f"docid: {', '.join(map(str, ids[:8]))}{' ...' if len(ids) > 8 else ''}")
        out.append("  đường đi trong cây B: " + " -> ".join(
            f"khối {b} (tầng {h}, {num(size)} byte)" for b, h, size in path))
    raw_lines.append(f"byte thô của '{rare}': {found[rare][1].hex(' ')}")
    raw_lines.append(f"  giải mã ra docid: {found[rare][2]}")
    common, moves = intersect(found[words[0]][2], found[words[1]][2])
    lines.append(f"giao hai danh sách '{words[0]}' và '{words[1]}' làm bằng tay: {num(moves)} bước, còn {num(len(common))} dòng: "
                 f"{', '.join(map(str, common[:8]))} ...")
    lines.append(f"câu MATCH '{' '.join(words)}' trả về: {num(len(rows1))} dòng: {', '.join(str(r[0]) for r in rows1[:8])} ...")
    k.evidence("Chỉ mục đảo đọc thẳng từ các bảng của FTS4", [], lines,
               "SELECT term, documents FROM terms;  SELECT root FROM products_fts_segdir;  SELECT block FROM products_fts_segments")
    s_path = k.tag("đường đi trong cây B", nth=0)
    k.evidence("Danh sách dòng của một từ hiếm, từng byte trong tệp database", [], raw_lines,
               "SELECT block FROM products_fts_segments", extra=True)
    s_raw = k.tag("byte thô")
    s_word = [k.tag(f"từ '{w}'") for w in words]
    s_hand, s_match = k.tag("làm bằng tay"), k.tag("câu MATCH")

    # Kết quả có giống nhau không
    ids0, ids1 = {r[0] for r in rows0}, {r[0] for r in rows1}
    only = [r for r in rows0 if r[0] not in ids1]
    explained = [r for r in only if not set(words) <= set(re.findall(r"\w+", fold(r[1])))]
    whole = {r[0] for r in db.execute(
        "SELECT id FROM products WHERE " + " AND ".join("' ' || folded || ' ' LIKE ?" for _ in words),
        [f"% {w} %" for w in words])}
    count = lambda match: db.execute("SELECT count(*) FROM products_fts WHERE products_fts MATCH ?", [match]).fetchone()[0]
    prefix_terms = [t for t in sorted(counts) if t.startswith("de")]
    examples = list({re.sub(r" mẫu.*", "", r[1]): r for r in reversed(only)}.values())[:3]
    k.evidence("Hai cách có trả về cùng kết quả không",
               [f"LIKE có mà FTS không có: {num(len(only))} dòng, ví dụ:", *(f"  {i}: {n}" for i, n in examples),
                f"trong đó tên không chứa đủ hai từ riêng '{words[0]}' và '{words[1]}': {num(len(explained))} dòng"],
               [f"FTS có mà LIKE không có: {len(ids1 - ids0)} dòng",
                f"LIKE nhưng ép khớp nguyên từ ('% {words[0]} %'): {num(len(whole))} dòng, giống hệt FTS: {whole == ids1}",
                f"gõ dở, MATCH 'quan de*': {num(count('quan de*'))} dòng; các từ bắt đầu bằng 'de' trong chỉ mục: {prefix_terms}",
                *(f"  MATCH 'quan {t}': {num(count('quan ' + t))} dòng" for t in prefix_terms)], extra=True)
    t_only, s_whole, s_prefix = k.tag("LIKE có mà"), k.tag("ép khớp"), k.tag("gõ dở")

    took = milliseconds({"LIKE": lambda: search_before(db, TYPED), "FTS4": lambda: search_after(db, TYPED),
                         f"LIKE, từ hiếm {rare}": lambda: search_before(db, rare),
                         f"FTS4, từ hiếm {rare}": lambda: search_after(db, rare)})
    timing = lambda kind: [f"{name}: trung vị {spread(v)[0]} ms (từ {spread(v)[1].replace('-', ' đến ')})"
                           for name, v in took.items() if name.startswith(kind)]
    k.evidence("Thời gian tìm trên SQLite, 9 lượt xen kẽ", timing("LIKE"), timing("FTS4"), "time.perf_counter() quanh hàm tìm kiếm")
    t_time, t_rare = k.tag("LIKE: trung vị"), k.tag(f"LIKE, từ hiếm {rare}")
    s_time, s_rare = k.tag("FTS4: trung vị"), k.tag(f"FTS4, từ hiếm {rare}")
    # tính từ chính các số đã in ra, để người xem chia lại được
    faster = lambda slow, fast: num(round(float(spread(took[slow])[0]) / float(spread(took[fast])[0])))
    k.table([["bảng products", f"{num(pages0)}", f"{num(pages0 * page)}", f"{load:.2f} s"],
             ["thêm chỉ mục FTS4", f"{num(pages1 - pages0)}", f"{num((pages1 - pages0) * page)}", f"{build:.2f} s"]],
            ["dung lượng", "số trang", "byte", "thời gian ghi"], extra=True)
    k.print(f"  Máy: {labkit.machine()}")

    doc = "https://www.sqlite.org/fts3.html"
    blocks = len(found[words[0]][0])
    claims = [
        (f"Chỉ mục thường xếp tên theo thứ tự từ chữ cái đầu. LIKE '%{words[1]}%' không biết chữ cái đầu nên không tra được: "
         "có chỉ mục thường thì kế hoạch vẫn là SCAN, tức là đọc mọi dòng. Chỉ mục thường giúp được phép so bằng "
         "(SEARCH), phép so khoảng, và mẫu chỉ có phần đầu như 'den%' khi cách so chữ hoa, chữ thường của LIKE khớp với chỉ mục. "
         "Dấu % đứng đầu mới là thứ buộc phải đọc cả bảng.",
         [t_scan, t_like, t_equal, "https://www.sqlite.org/optoverview.html#the_like_optimization"]),
        (f"Vòng lặp chạy từ lệnh đầu tới Next, mỗi dòng một vòng: lấy cột folded, gọi hàm like, không khớp thì nhảy tới Next. "
         f"{num(N)} dòng cho ra {num(steps0)} lệnh, tức khoảng {round(steps0 / N)} lệnh mỗi dòng.", [t_loop, t_steps]),
        (f"Với FTS, vòng lặp chỉ chạy trên {num(len(rows1))} dòng kết quả nên còn {num(steps1)} lệnh. Con số này chưa gồm việc bên "
         "trong FTS: tra từ và giao danh sách là mã C nằm trọn trong lệnh VFilter và VNext, máy ảo không đếm được. "
         "Phần đó được tính riêng ở bước 5.", [s_loop, s_steps]),
        ("Chữ SCAN trong kế hoạch mới là đi lần lượt qua các dòng mà chỉ mục trả về, không phải quét bảng. "
         f"FTS4 xếp các từ theo thứ tự trong một cây B gọi là segment. Tìm từ '{words[0]}' chỉ đọc {blocks} khối: mỗi tầng so từ "
         "cần tìm với các từ mốc để chọn khối con, tới lá thì gặp từ đó và danh sách dòng đi liền sau nó. "
         f"Hai danh sách dài tổng cộng {num(sum(len(found[w][1]) for w in words))} byte, còn quét bảng phải đọc {num(pages0 * page)} byte.", [s_plan, s_path, doc + "#data_structures"]),
        (f"Hai danh sách '{words[0]}' và '{words[1]}' đều đã sắp theo docid nên lấy phần chung bằng một lượt đi song song, "
         f"{num(moves)} bước so số. Kết quả làm tay trùng với câu MATCH.", [*s_word, s_hand, s_match]),
        (f"Nhanh hơn bao nhiêu lần là tùy từ khóa. '{' '.join(words)}' gồm hai từ rất phổ biến, FTS vẫn phải đi hết hai danh sách "
         f"dài rồi lấy tên của {num(len(rows1))} dòng, nên chỉ nhanh khoảng {faster('LIKE', 'FTS4')} lần. Từ hiếm '{rare}' chỉ nằm ở "
         f"{counts[rare]} dòng, nhanh khoảng {faster(f'LIKE, từ hiếm {rare}', f'FTS4, từ hiếm {rare}')} lần. "
         "LIKE thì lần nào cũng đọc cả bảng.", [t_time, s_time, t_rare, s_rare]),
        ("Danh sách được nén: docid ghi bằng hiệu với số đứng trước, mỗi số chiếm vừa đủ byte cần dùng (varint), "
         "kèm vị trí của từ trong tên. Số 00 kết thúc phần của một dòng.", [s_raw, doc + "#doclist_format"]),
        ("unicode61 mặc định chỉ bỏ được dấu của chữ có một dấu như á, ơ, còn chữ mang hai dấu như ữ, ẫ thì giữ nguyên. "
         "Tùy chọn remove_diacritics=2 sửa được chỗ đó, nhưng đ vẫn là đ, vì trong Unicode đ là một chữ cái riêng chứ "
         "không phải d cộng dấu. Vì vậy fold() tự bỏ dấu và đổi đ trước khi lập chỉ mục.",
         [t_token, t_token2, s_token, doc + "#tokenizer"]),
        ("LIKE khớp cả chuỗi nằm giữa từ, ví dụ 'ao' trong 'bao', 'chao', 'cao' hoặc 'den' trong 'denim'. FTS so nguyên từ. "
         "Ép LIKE so nguyên từ thì hai bên giống hệt nhau, nên phần chênh chỉ do cách hiểu từ khóa.", [t_only, s_whole]),
        ("Các từ nằm theo thứ tự nên những từ có cùng phần đầu đứng cạnh nhau. Tìm khi gõ dở chỉ là đọc một đoạn liền nhau "
         "trong cây rồi gộp các danh sách.", [s_prefix, doc + "#termprefix"]),
    ]
    checks = [
        ("Chỉ mục thường không giúp LIKE '%...%'", plan_like.startswith("SCAN") and plan_equal.startswith("SEARCH")),
        ("SQLite: kế hoạch đổi từ SCAN sang chỉ mục full-text", "SCAN products" in plan0[0] and any("VIRTUAL TABLE INDEX" in p for p in plan1),
         f"{plan0[0]} | {plan1[0]}"),
        ("SQLite: ít lệnh máy ảo hơn", steps1 < steps0, f"{num(steps0)} còn {num(steps1)}"),
        ("Danh sách đọc từ byte thô khớp số dòng fts4aux báo", all(len(ids) == counts[w] for w, (_, _, ids) in found.items())),
        ("Giao hai danh sách làm tay trùng kết quả MATCH", common == [r[0] for r in rows1], f"{num(len(common))} dòng"),
        ("Mọi dòng chỉ LIKE tìm thấy đều vì chuỗi nằm trong từ khác",
         len(only) == len(explained) and not ids1 - ids0 and whole == ids1, f"{num(len(only))} dòng"),
    ]
    return claims, checks


def required_trigrams(term):
    """Trigram mà tên nào chứa term cũng phải có. Hai đầu của '%term%' để ngỏ nên không thêm khoảng trắng ở đó."""
    words, found = term.split(), set()
    for n, w in enumerate(words):
        w = ("  " if n else "") + w + (" " if n < len(words) - 1 else "")
        found |= {w[i:i + 3] for i in range(len(w) - 2)}
    return sorted(found)


def postgres_part(k, names):
    like = lambda term: f"SELECT id, name FROM products WHERE folded LIKE '%{term}%'"
    explain = lambda sql: "EXPLAIN (ANALYZE, BUFFERS, COSTS OFF) " + sql
    ids_of = lambda s, term: s.query(f"SELECT count(*), md5(string_agg(id::text, ',' ORDER BY id)) FROM products WHERE folded LIKE '%{term}%'")[0]
    with labkit.postgres() as session:
        s = session("S")
        s.query("CREATE TABLE products(id int GENERATED ALWAYS AS IDENTITY PRIMARY KEY, name text, folded text)")
        labkit.sh(["docker", "exec", "-i", labkit.PG, "psql", "-U", "postgres", "-q", "-c", "COPY products(name, folded) FROM STDIN"],
                  stdin="".join(f"{n}\t{fold(n)}\n" for n in names), timeout=120)
        s.query("VACUUM ANALYZE products")
        s.query("SET max_parallel_workers_per_gather = 0")      # một tiến trình cho kế hoạch dễ đọc
        s.query(like(PG_TERM))      # nạp bảng vào bộ nhớ đệm để hai bên cùng điều kiện
        before = s.query(explain(like(PG_TERM)))
        before_short = s.query(explain(like("ao")))
        same0 = ids_of(s, PG_TERM)

        s.query("CREATE EXTENSION pg_trgm")
        start = time.perf_counter()
        s.query("CREATE INDEX products_trgm ON products USING gin (folded gin_trgm_ops)")
        build = time.perf_counter() - start
        s.query("VACUUM ANALYZE products")
        after = s.query(explain(like(PG_TERM)))
        after_short = s.query(explain(like("ao")))
        s.query("SET enable_seqscan = off")
        forced = s.query(explain(like("ao")))
        s.query("RESET enable_seqscan")
        same1 = ids_of(s, PG_TERM)
        time0, time1 = [], []
        for _ in range(9):      # xen kẽ: tắt rồi bật lại quyền dùng chỉ mục
            s.query("SET enable_bitmapscan = off")
            time0.append(execution_ms(s.query(explain(like(PG_TERM)))))
            s.query("RESET enable_bitmapscan")
            time1.append(execution_ms(s.query(explain(like(PG_TERM)))))
        trigrams = s.query("SELECT show_trgm($1)", PG_TERM)[0]
        needed = required_trigrams(PG_TERM)
        array = "ARRAY[" + ",".join(f"'{t}'" for t in needed) + "]"
        postings = s.query(f"SELECT '\"' || t || '\"', count(*) FROM products, unnest(show_trgm(folded)) t WHERE t = ANY({array}) GROUP BY t ORDER BY 2")
        together = int(s.query(f"SELECT count(*) FROM products WHERE show_trgm(folded) @> {array}")[0])
        rejected = s.query(f"SELECT id, folded FROM products WHERE show_trgm(folded) @> {array} AND folded NOT LIKE '%{PG_TERM}%' ORDER BY id LIMIT 2")
        sizes = s.query("SELECT pg_relation_size('products'), pg_relation_size('products_trgm')")[0].split(" | ")

    number = lambda lines, text: next((int(re.search(text + r"\D*(\d+)", l)[1]) for l in lines if re.search(text, l)), None)
    k.evidence(f"PostgreSQL: tìm '{PG_TERM}' (có khoảng trắng ở giữa)", before, after, explain(like(PG_TERM)), extra=True)
    t_seq, t_removed = k.tag("Seq Scan", "T"), k.tag("Rows Removed by Filter", "T")
    s_bitmap, s_recheck = k.tag("Bitmap Index Scan", "S"), k.tag("Rows Removed by Index Recheck", "S")
    k.evidence("Trigram của từ khóa và danh sách dòng của từng trigram", [],
               [f"show_trgm: {trigrams}", f"trigram bắt buộc phải có với LIKE '%{PG_TERM}%': {needed}",
                *(f"trigram {p}" for p in postings), f"số dòng có đủ các trigram đó: {num(together)}",
                *(f"có đủ trigram nhưng không khớp: {r}" for r in rejected)], f"SELECT show_trgm('{PG_TERM}')", extra=True)
    s_show, s_need, s_all, s_reject = (k.tag(t) for t in ("show_trgm:", "bắt buộc", "có đủ các trigram", "nhưng không khớp"))
    k.evidence("Từ khóa 2 ký tự 'ao' không được giúp gì", before_short, after_short, explain(like("ao")), extra=True)
    s_short = k.tag("Seq Scan", "S")
    k.evidence("Ép PostgreSQL dùng chỉ mục cho 'ao'", [], forced, "SET enable_seqscan = off", extra=True)
    s_forced, s_forced_rows = k.tag("Bitmap Index Scan", "S"), k.tag("Rows Removed by Index Recheck", "S")
    k.table([["quét toàn bảng", *spread(time0)], ["chỉ mục GIN", *spread(time1)]],
            ["PostgreSQL, Execution Time ms (9 lượt xen kẽ)", "trung vị", "nhỏ nhất-lớn nhất"], extra=True)
    k.table([["bảng products", f"{num(int(sizes[0]))}", ""], ["chỉ mục GIN", f"{num(int(sizes[1]))}", f"{build:.2f} s"]],
            ["dung lượng", "byte", "thời gian tạo"], extra=True)

    trgm = "https://www.postgresql.org/docs/17/pgtrgm.html"
    index_rows = number([l for l in after if "Bitmap Index Scan" in l], r"rows=")
    forced_rows = number([l for l in forced if "Bitmap Index Scan" in l], r"rows=")
    removed = number(after, "Rows Removed by Index Recheck")
    claims = [
        (f"PostgreSQL chưa có chỉ mục cũng đọc cả bảng rồi bỏ đi {num(number(before, 'Rows Removed by Filter'))} dòng.", [t_seq, t_removed]),
        ("pg_trgm cắt chữ thành các cụm 3 ký tự, thêm khoảng trắng ở đầu và cuối mỗi từ. Chỉ mục GIN cũng là chỉ mục đảo, "
         "nhưng khóa là trigram chứ không phải từ, nên tìm được cả chuỗi nằm giữa từ.",
         [s_show, trgm, "https://www.postgresql.org/docs/17/gin.html"]),
        (f"Tên chứa từ khóa thì chắc chắn chứa đủ các trigram bắt buộc. GIN giao các danh sách đó và đưa ra {num(index_rows)} dòng ứng viên.",
         [s_need, s_all, s_bitmap]),
        (f"Đủ trigram chưa chắc đã khớp, vì các cụm có thể nằm rời nhau. PostgreSQL đọc lại từng ứng viên, so lại bằng LIKE "
         f"(Recheck) và bỏ {num(removed)} dòng.", [s_reject, s_recheck]),
        ("'ao' chỉ có 2 ký tự, LIKE '%ao%' không suy ra được trigram nào nên có chỉ mục vẫn quét toàn bảng. "
         f"Ép dùng chỉ mục thì nó đưa ra cả {num(forced_rows)} dòng để kiểm tra lại, tức là làm thêm việc chứ không bớt.",
         [s_short, s_forced, s_forced_rows, trgm + "#PGTRGM-INDEX"]),
    ]
    checks = [
        ("PostgreSQL: kế hoạch đổi từ Seq Scan sang chỉ mục trigram", "Seq Scan" in before[0] and any("products_trgm" in l for l in after)),
        ("Hai kế hoạch trả về đúng cùng các dòng", same0 == same1, same0),
        ("Số dòng ứng viên của GIN bằng số dòng có đủ trigram, tự đếm riêng", index_rows == together, f"{num(index_rows)} = {num(together)}"),
        ("Từ khóa 2 ký tự vẫn quét toàn bảng", any("Seq Scan" in l for l in after_short) and forced_rows == N,
         f"ép dùng chỉ mục thì phải kiểm tra lại {num(forced_rows)} dòng"),
    ]
    return claims, checks


def execution_ms(plan_lines):
    return float(next(re.search(r"Execution Time: ([\d.]+)", l)[1] for l in plan_lines if "Execution Time" in l))
