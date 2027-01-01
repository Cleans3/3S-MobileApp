package masterPack;

import javacard.framework.Shareable;

/** Cac phuong thuc applet chu cho phep applet khac goi. */
public interface masterInterface extends Shareable {
    public short getArray(byte[] array);

    public byte tinhDiem(byte diemToan, byte diemVan);
}
