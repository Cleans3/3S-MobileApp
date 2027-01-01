import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.smartcardio.*;

/** Host bai 1: gui chuoi xuong the, nhan lai va in rieng tung thong tin. */
public class HostBai1 {
    public static void main(String[] args) throws Exception {
        Card card = TerminalFactory.getDefault().terminals().list().get(0).connect("*");
        CardChannel channel = card.getBasicChannel();
        channel.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x00, HexFormat.of().parseHex("11223344770001")));

        String gui = "CT070132|Do Ngoc Huy|CNTT|01/09/2026";
        ResponseAPDU r = channel.transmit(
                new CommandAPDU(0x80, 0x01, 0x00, 0x00, gui.getBytes(StandardCharsets.UTF_8), 256));
        if (r.getSW() != 0x9000) {
            System.out.printf("Loi: %04X%n", r.getSW());
            return;
        }
        String[] f = new String(r.getData(), StandardCharsets.UTF_8).split("\\|");
        System.out.println("Ma nhan vien : " + f[0]);
        System.out.println("Ho ten       : " + f[1]);
        System.out.println("Phong ban    : " + f[2]);
        System.out.println("Ngay vao lam : " + f[3]);
        card.disconnect(false);
    }
}
