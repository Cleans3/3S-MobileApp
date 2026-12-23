import re

ID = "b1"
TITLE = "Decode ảnh theo đúng cỡ hiển thị"
SLIDES = "17, 31, 37"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/data/DecodeSize.kt"
MEM = "https://developer.android.com/topic/performance/graphics/manage-memory"
LOAD = "https://developer.android.com/topic/performance/graphics/load-bitmap"
DEBUG_CPP = "https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/core/jni/android_os_Debug.cpp#169"
BITMAP_CPP = "https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/libs/hwui/hwui/Bitmap.cpp#171"
FACTORY_CPP = "https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/libs/hwui/jni/BitmapFactory.cpp#392"
SAMPLED = "https://android.googlesource.com/platform/external/skia/+/refs/tags/android-14.0.0_r1/src/codec/SkSampledCodec.cpp#24"
JPEG = "https://android.googlesource.com/platform/external/skia/+/refs/tags/android-14.0.0_r1/src/codec/SkJpegCodec.cpp#519"
OPTIONS = "https://developer.android.com/reference/android/graphics/BitmapFactory.Options#inSampleSize"


def kv(line):
    return dict(re.findall(r"(\S+?)=(\S+)", line))


def num(n):
    return f"{n:,}".replace(",", ".")


def mb(n):
    """MB thập phân (1.000.000 byte), cùng đơn vị với slide 17."""
    return f"{n / 1e6:.1f}".replace(".", ",") + " MB"


def run(k):
    k.problem("""
        Ảnh sản phẩm thật 4288 x 2848 điểm ảnh, tệp JPEG khoảng 3,5 MB, nhưng ô trên màn hình chỉ cỡ 512 x 384.
        Decode (giải nén JPEG thành từng điểm ảnh) nguyên cỡ thì RAM tính theo số điểm ảnh, không theo dung lượng tệp.
        App giữ 3 ảnh cùng lúc, đo kích thước ảnh, số byte Bitmap chiếm và mức tăng của native heap (vùng nhớ C/C++
        của tiến trình, ngoài heap Java) sau mỗi lần decode.""")
    k.code((SRC, "b1-before"), (SRC, "b1-after"),
           "inJustDecodeBounds = true chỉ đọc phần đầu tệp để lấy kích thước. inSampleSize = n lấy 1 điểm ảnh cho mỗi "
           "n điểm theo mỗi chiều.")

    before, after, probe = (k.android("B1", v) for v in ("before", "after", "probe"))
    k.evidence("Decode 3 ảnh, giữ cả 3 trong RAM, rồi recycle()", before, after,
               "adb shell am start ... --es demo B1 --es variant before|after   (log OPTDEMO)")
    file_bytes = int(kv(before[0])["file_bytes"])
    rows = {}
    for side, lines in (("T", before), ("S", after)):
        img = [kv(l) for l in lines if l.startswith("image=")]
        rows[side] = img
    full, small = rows["T"][0], rows["S"][0]
    fw, fh = map(int, full["size"].split("x"))
    sw, sh_ = map(int, small["size"].split("x"))
    t_img, s_img = k.tag("image=1", "T"), k.tag("image=1", "S")
    t_rec, s_rec = k.tag("recycle", "T"), k.tag("recycle", "S")
    t_file = k.tag("file_bytes", "T")

    k.evidence("Hỏi thẳng bộ giải nén: chỉ đọc kích thước, rồi từng inSampleSize (5 lần mỗi mức, trung vị)", [], probe,
               "adb shell am start ... --es demo B1 --es variant probe")
    p = {kv(l).get("sample"): kv(l) for l in probe if l.startswith("sample=")}
    bounds = kv(probe[0])
    s_bounds = k.tag("bounds_only", "S")
    s_p3, s_p4 = k.tag("sample=3 ", "S"), k.tag("sample=4 ", "S")
    s_p1 = k.tag("sample=1 ", "S")

    native_full = [int(r["native_delta"]) for r in rows["T"]]
    java_full = [int(r["java_delta"]) for r in rows["T"]]
    k.table([["tệp JPEG", "", f"{num(file_bytes)}", mb(file_bytes)],
             ["decode nguyên cỡ", full["size"], f"{num(int(full['allocation_bytes']))}", mb(int(full['allocation_bytes']))],
             [f"inSampleSize = {sw and fw // sw}", small["size"], f"{num(int(small['allocation_bytes']))}", mb(int(small['allocation_bytes']))],
             ["tính tay 4288 x 2848 x 4", "", f"{num(fw * fh * 4)}", mb(fw * fh * 4)]],
            ["", "kích thước", "byte", "1 MB = 1.000.000 byte"])
    ratio = int(full["allocation_bytes"]) / int(small["allocation_bytes"])
    k.table([[f"{r1['size']} x3", f"{num(sum(int(r['native_delta']) for r in rows[s]))}",
              f"{num(sum(int(r['java_delta']) for r in rows[s]))}", f"{num(-int(kv(l)['native_delta']))}"]
             for s, r1, l in (("T", full, before[-1]), ("S", small, after[-1]))],
            ["giữ 3 ảnh", "native heap tăng (byte)", "heap Java tăng (byte)", "recycle() trả lại (byte)"], extra=True)

    k.internals([
        (f"Bitmap ARGB_8888 tốn 4 byte cho mỗi điểm ảnh: {fw} x {fh} x 4 = {num(fw * fh * 4)} byte, đúng bằng "
         f"allocationByteCount, dù tệp JPEG chỉ {num(file_bytes)} byte. RAM phụ thuộc số điểm ảnh, không phụ thuộc mức nén.",
         [t_file, t_img, MEM]),
        (f"Từ Android 8, điểm ảnh nằm ở native heap, heap Java chỉ giữ một đối tượng nhỏ bọc ngoài. Mỗi ảnh làm native "
         f"heap tăng khoảng {mb(native_full[0])}, heap Java gần như không đổi ({num(java_full[0])} byte, là nhiễu của GC). "
         "Vì vậy phải đo bằng Debug.getNativeHeapAllocatedSize(), con số mallinfo().uordblks của malloc.",
         [t_img, MEM, DEBUG_CPP]),
        ("Bitmap thường được cấp bằng calloc(size) trong hwui, nên recycle() trả đúng chừng ấy byte cho malloc ngay, "
         "không chờ GC.", [t_rec, s_rec, BITMAP_CPP]),
        (f"inJustDecodeBounds chỉ đọc phần đầu tệp: trả về null, đã biết {bounds['size']} mà native heap chỉ tăng "
         f"{bounds['native_delta']} byte.", [s_bounds]),
        ("Với JPEG, mẫu 2, 4, 8 được libjpeg-turbo làm ngay trong lúc giải nén (bỏ bớt hệ số DCT, scale 1/2, 1/4, 1/8), "
         f"nên giải nén cũng nhanh hơn: nguyên cỡ {p['1']['decode_ms_median'].replace('.', ',')} ms, mẫu 4 còn {p['4']['decode_ms_median'].replace('.', ',')} ms.",
         [s_p1, s_p4, SAMPLED, JPEG, FACTORY_CPP]),
        (f"Tài liệu ghi inSampleSize được làm tròn xuống lũy thừa của 2, nhưng trên Android 14 inSampleSize = 3 cho ra "
         f"{p['3']['size']}, tức 4288 / 3. Skia không tìm được hệ số libjpeg chia hết nên tự lấy mẫu từng hàng, từng cột "
         "sau khi giải nén. Nên dùng lũy thừa của 2 như hàm của Android Developers.", [s_p3, OPTIONS, SAMPLED, LOAD]),
    ])

    k.check("allocationByteCount = rộng x cao x 4", int(full["allocation_bytes"]) == fw * fh * 4 and int(small["allocation_bytes"]) == sw * sh_ * 4)
    k.check("Điểm ảnh nằm ở native heap (lệch dưới 5% so với allocationByteCount)",
            all(abs(int(r["native_delta"]) - int(r["allocation_bytes"])) < int(r["allocation_bytes"]) * 0.05 for r in rows["T"]),
            f"{native_full}")
    k.check("Heap Java tăng chưa tới 2% số byte điểm ảnh", all(abs(j) < int(full["allocation_bytes"]) * 0.02 for j in java_full))
    k.check("Ảnh sau vẫn phủ kín ô 512 x 384", sw >= 512 and sh_ >= 384, small["size"])
    k.check("Ảnh sau nhỏ hơn ít nhất 16 lần", ratio >= 16, f"{ratio:.0f} lần")
    k.check("inJustDecodeBounds không cấp phát điểm ảnh", bounds["bitmap"] == "null" and int(bounds["native_delta"]) < 65536)
    k.tradeoff("""
        Ảnh đã thu nhỏ không phóng to lại cho nét được: màn xem chi tiết phải decode lại ở cỡ lớn hơn. Lũy thừa của 2 có
        thể cho ảnh lớn hơn ô tới gần 4 lần số điểm ảnh; muốn sát hơn thì dùng inDensity/inTargetDensity hoặc để thư viện
        như Coil tự làm. Thời gian decode đo trên máy ảo, CPU của máy tính, không phải điện thoại.""")
