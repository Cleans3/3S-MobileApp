package shelftap.server.auth;

/** The label the app gives its phone. Shown back to the member, so control and direction characters are dropped. */
final class DeviceNames {
    static final int MAX = 60;

    private DeviceNames() {
    }

    /** Null for nothing usable. */
    static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").replaceAll("\\s+", " ").strip();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > MAX ? s.substring(0, MAX) : s;
    }
}
