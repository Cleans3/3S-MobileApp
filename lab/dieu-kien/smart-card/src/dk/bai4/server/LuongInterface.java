package dk.bai4.server;

import javacard.framework.Shareable;

public interface LuongInterface extends Shareable {
    /** Muc luong (trieu dong) cua nhan vien, hoac -1 neu ma khong ton tai. */
    public byte xemLuong(byte maNV);
}
