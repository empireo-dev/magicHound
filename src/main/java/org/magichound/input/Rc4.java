package org.magichound.input;

/**
 * Standard ARCFOUR (RC4) stream cipher with running state. One instance tracks
 * one direction of a gateway connection; the keystream is continuous across
 * {@link #process(byte[])} calls. Encryption and decryption are the same op.
 */
public final class Rc4 {
    private final int[] s = new int[256];
    private int i;
    private int j;

    public Rc4(byte[] key) {
        if (key == null || key.length == 0) throw new IllegalArgumentException("Empty RC4 key");
        for (int n = 0; n < 256; n++) s[n] = n;
        int k = 0;
        for (int n = 0; n < 256; n++) {
            k = (k + s[n] + (key[n % key.length] & 0xff)) & 0xff;
            int t = s[n];
            s[n] = s[k];
            s[k] = t;
        }
    }

    public byte[] process(byte[] in) {
        var out = new byte[in.length];
        int li = i, lj = j;
        for (int n = 0; n < in.length; n++) {
            li = (li + 1) & 0xff;
            lj = (lj + s[li]) & 0xff;
            int t = s[li];
            s[li] = s[lj];
            s[lj] = t;
            out[n] = (byte) (in[n] ^ s[(s[li] + s[lj]) & 0xff]);
        }
        i = li;
        j = lj;
        return out;
    }
}
