import base64, re

import labkit

ID = "e1"
TITLE = "Giữ khóa trong Keystore, mã hóa token và certificate pinning"
SLIDES = "23, 35"
NEEDS = ("android",)

SRC = "android/app/src/main/kotlin/optdemo/data/KeystorePinning.kt"
KS = "https://developer.android.com/privacy-and-security/keystore"
LEVEL = "https://developer.android.com/reference/android/security/keystore/KeyInfo#getSecurityLevel()"
ENCODED = "https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/keystore/java/android/security/keystore2/AndroidKeyStoreKey.java#101"
DB = "https://android.googlesource.com/platform/system/security/+/refs/tags/android-14.0.0_r1/keystore2/src/database.rs#865"
GCM = "https://nvlpubs.nist.gov/nistpubs/Legacy/SP/nistspecialpublication800-38d.pdf"
PINNER = "https://github.com/square/okhttp/blob/parent-5.5.1/okhttp/src/commonJvmAndroid/kotlin/okhttp3/CertificatePinner.kt#L157"
CONNECT = "https://github.com/square/okhttp/blob/parent-5.5.1/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/connection/ConnectPlan.kt#L410"
TOKEN = "demo-refresh-token-1"


def root_shell(k, command):
    return [l for l in k.adb("shell", command).splitlines() if l.strip()]


def run(k):
    pkg = labkit.PACKAGE
    k.problem(f"""
        App lưu refresh token. Máy đã root (ở đây là máy ảo, adb root), bản sao lưu hay công cụ gỡ lỗi đọc thẳng được
        thư mục dữ liệu /data/data/{pkg}. Phần 2: Wi-Fi giả đưa ra một chứng chỉ khác, hợp lệ, cho cùng tên miền.
        Bản release không debuggable, nên demo đọc tệp bằng quyền root chứ không qua run-as.""")
    k.code((SRC, "e1-token-before"), (SRC, "e1-token-after"))

    before = k.android("E1", "before")
    t_file = root_shell(k, f"id -un; cat /data/data/{pkg}/shared_prefs/session_before.xml")
    after = k.android("E1", "after")
    stored = root_shell(k, f"cat /data/data/{pkg}/shared_prefs/session_after.xml")
    blob = re.search(r">([^<]+)</string>", "\n".join(stored))[1]
    raw = base64.b64decode(blob)
    uid = re.search(rf"package:{re.escape(pkg)} uid:(\d+)", k.adb("shell", "pm", "list", "packages", "-U", pkg))[1]
    k.evidence("Đọc tệp token bằng quyền root sau khi app lưu", [*before, *t_file],
               [*after, *stored, f"base64 giải ra {len(raw)} byte: iv={raw[:12].hex()} | bản mã={raw[12:-16].hex()} | nhãn={raw[-16:].hex()}",
                f"có chứa '{TOKEN}': {TOKEN.encode() in raw}"],
               f"adb shell cat /data/data/{pkg}/shared_prefs/session_before.xml | session_after.xml")
    t_plain, s_cipher = k.tag(TOKEN + "</string>", "T"), k.tag("base64 giải ra", "S")
    s_iv1, s_iv = k.tag("write=1", "S"), k.tag("write=2", "S")
    s_key, s_flip = k.tag("key_class=", "S"), k.tag("flip byte", "S")
    s_soft, s_ks = k.tag("encrypt key=in_process", "S"), k.tag("encrypt key=keystore", "S")
    s_soft_key = k.tag("in_process_key", "S")

    where = root_shell(k, f"ls -l /data/data/{pkg}/; ls -lZ /data/misc/keystore/persistent.sqlite; "
                          "ps -A -o USER,PID,NAME | grep -E 'keystore2|keymint'; "
                          f"sqlite3 /data/misc/keystore/persistent.sqlite \"SELECT alias, namespace FROM keyentry WHERE namespace = {uid}\"")
    k.evidence(f"Khóa không nằm trong thư mục của app (uid của app = {uid})", [], where,
               "adb shell ls; ps; sqlite3 /data/misc/keystore/persistent.sqlite 'SELECT alias, namespace FROM keyentry'", extra=True)
    s_db, s_row = k.tag("persistent.sqlite", "S"), k.tag(f"session|{uid}", "S")
    s_proc = k.tag("keystore2", "S")
    s_mint = k.tag("keymint", "S")

    k.code((SRC, "e1-pin-before"), (SRC, "e1-pin-after"))
    pin_b, pin_a = k.android("E1", "pin-before"), k.android("E1", "pin-after")
    k.evidence("Hai server cùng tên localhost, chứng chỉ do hai CA khác nhau cấp, máy tin cả hai CA", pin_b, pin_a,
               "adb shell am start ... --es demo E1 --es variant pin-before|pin-after")
    t_fake, s_fake = k.tag("server=fake http=200", "T"), k.tag("SSLPeerUnverifiedException", "S")
    t_seen, s_seen = k.tag("server=fake requests_received", "T"), k.tag("server=fake requests_received", "S")
    s_pins = k.tag("Pinned certificates", "S")
    s_real = k.tag("server=real http=200", "S")

    level = re.search(r"security_level=(\S+)", k.tags[s_key])[1]
    ms = lambda tag: re.search(r"median_ms=([\d.]+)", k.tags[tag])[1]
    k.internals([
        ("Trước: SharedPreferences là một tệp XML thường. Quyền tệp chỉ chặn app khác; root đọc được nguyên văn token.", [t_plain]),
        (f"Sau: tệp chỉ còn 12 byte iv (số dùng một lần), bản mã dài đúng bằng token và 16 byte nhãn xác thực của "
         f"AES-GCM, tổng {len(raw)} byte. Hai lần lưu cùng token cho hai iv và hai bản mã khác nhau.", [s_cipher, s_iv1, s_iv, GCM]),
        ("Khóa AES sinh trong Android Keystore: app chỉ cầm một tham chiếu, getEncoded() luôn trả về null vì mã nguồn "
         "của lớp đó viết cứng như vậy. Mã hóa chạy ở tiến trình hệ thống keystore2 qua binder, nên mỗi lần gọi chậm "
         f"hơn khóa trong tiến trình ({ms(s_ks)} so với {ms(s_soft)} ms, trung vị 50 lần).", [s_key, s_soft_key, s_soft, s_ks, ENCODED, KS]),
        ("Khóa được ghi trong cơ sở dữ liệu của keystore2 ở /data/misc/keystore, thuộc người dùng keystore, đánh dấu "
         "bằng uid của app. Thư mục của app không có tệp khóa nào.", [s_db, s_row, s_proc, DB]),
        (f"securityLevel = {level}: máy ảo chạy KeyMint bằng phần mềm, không có TEE (vùng thực thi tách biệt của chip) "
         "hay StrongBox. Khóa được tách khỏi tiến trình app nhưng không được phần cứng bảo vệ. Trên điện thoại có TEE, "
         "cùng mã này cho TRUSTED_ENVIRONMENT.", [s_key, LEVEL, KS]),
        (f"KeyMint chạy ở tiến trình riêng ({k.tags[s_mint].split()[-1]}), tách khỏi keystore2 và app. Tên tiến trình không cho "
         "biết khóa được bảo vệ bằng gì; căn cứ để nói phần mềm là securityLevel ở trên.", [s_mint, s_proc, s_key]),
        ("Đổi 1 bit ở bản mã thì nhãn GCM không khớp, doFinal() ném AEADBadTagException thay vì trả về dữ liệu sai.", [s_flip, GCM]),
        ("Pinning: sau bắt tay TLS, OkHttp lấy chuỗi chứng chỉ đã làm sạch, băm khóa công khai (SPKI) bằng SHA-256 và so "
         "với từng pin. Không khớp cái nào thì ném SSLPeerUnverifiedException trước khi gửi request, nên header "
         "Authorization không ra khỏi máy.", [t_fake, s_fake, s_pins, s_seen, PINNER, CONNECT]),
    ])
    k.check("Trước: root đọc được token nguyên văn", TOKEN in k.tags[t_plain])
    k.check("Sau: tệp không chứa token, đúng 12 + len(token) + 16 byte", TOKEN.encode() not in raw and len(raw) == 12 + len(TOKEN) + 16, f"{len(raw)} byte")
    k.check("Sau: app vẫn đọc lại được token", f"loaded={TOKEN}" in "\n".join(after))
    k.check("key.encoded của khóa Keystore là null", "key.encoded=null" in k.tags[s_key])
    k.check("Sửa 1 byte bị phát hiện", "AEADBadTagException" in k.tags[s_flip])
    k.check("Mức bảo mật được in đúng sự thật", level.split("(")[0] in {"0", "1", "2"}, level)
    k.check("Không pin: chứng chỉ lạ được chấp nhận và nhận được token", "http=200" in k.tags[t_fake] and "requests_received=1" in k.tags[t_seen])
    k.check("Có pin: chứng chỉ thật qua, chứng chỉ lạ bị chặn trước khi gửi", bool(s_real) and "requests_received=0" in k.tags[s_seen])
    k.tradeoff("""
        Cấu hình pin sai hoặc không có khóa dự phòng thì mọi bản đã cài mất kết nối khi server đổi chứng chỉ; vì vậy
        demo pin cả khóa thật lẫn một khóa dự phòng. Gọi Keystore phải qua tiến trình hệ thống, nên đặt ngoài luồng
        giao diện. Trên máy ảo khóa chỉ ở mức SOFTWARE: con số và kết luận về phần cứng chỉ đúng trên điện thoại có TEE.
        Mã hóa không cứu được token khi kẻ gian đã chạy được mã trong chính app: nó vẫn gọi Keystore giải mã hộ được.""")
