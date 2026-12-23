package com.eslam.flash.core;

/**
 * Minimal QR encoder: byte mode, error correction L, versions 1-6, all eight masks with the
 * standard penalty scoring. Self-contained so the app carries no QR library.
 */
public final class Qr {

    private static final int[] DATA_CODEWORDS = {19, 34, 55, 80, 108, 136};
    private static final int[] EC_PER_BLOCK = {7, 10, 15, 20, 26, 18};
    private static final int[] BLOCKS = {1, 1, 1, 1, 1, 2};
    private static final int[][] ALIGN = {
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34}
    };

    private final int version;
    private final int size;
    private final boolean[][] modules;
    private final boolean[][] reserved;

    private Qr(int version) {
        this.version = version;
        this.size = 17 + 4 * version;
        this.modules = new boolean[size][size];
        this.reserved = new boolean[size][size];
    }

    /** Encodes text; returns a matrix where true means a dark module. */
    public static boolean[][] encode(String text) {
        byte[] data = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int version = 0;
        for (int v = 1; v <= 6; v++) {
            int capacityBits = DATA_CODEWORDS[v - 1] * 8;
            int neededBits = 4 + 8 + data.length * 8;
            if (neededBits <= capacityBits) {
                version = v;
                break;
            }
        }
        if (version == 0) throw new IllegalArgumentException("too much data for QR v1-6: " + data.length);
        Qr qr = new Qr(version);
        qr.drawFunctionPatterns();
        byte[] codewords = qr.makeCodewords(data);
        qr.drawCodewords(codewords);
        qr.applyBestMask();
        return qr.modules;
    }

    public int version() {
        return version;
    }

    // ------------------------------------------------------------------ bit stream

    private byte[] makeCodewords(byte[] data) {
        int capacityBits = DATA_CODEWORDS[version - 1] * 8;
        BitBuffer bits = new BitBuffer(capacityBits + 16);
        bits.append(0b0100, 4);              // byte mode
        bits.append(data.length, 8);          // count, versions 1-9
        for (byte b : data) bits.append(b & 0xFF, 8);
        int terminator = Math.min(4, capacityBits - bits.length());
        bits.append(0, terminator);
        while (bits.length() % 8 != 0) bits.append(0, 1);

        int dataCodewords = DATA_CODEWORDS[version - 1];
        int pad = 0xEC;
        while (bits.length() < capacityBits) {
            bits.append(pad, 8);
            pad = pad == 0xEC ? 0x11 : 0xEC;
        }

        byte[] raw = bits.toBytes();
        int blocks = BLOCKS[version - 1];
        int ecPerBlock = EC_PER_BLOCK[version - 1];
        int dataPerBlock = dataCodewords / blocks;

        byte[][] dataBlocks = new byte[blocks][dataPerBlock];
        byte[][] ecBlocks = new byte[blocks][ecPerBlock];
        for (int b = 0; b < blocks; b++) {
            System.arraycopy(raw, b * dataPerBlock, dataBlocks[b], 0, dataPerBlock);
            ecBlocks[b] = reedSolomon(dataBlocks[b], ecPerBlock);
        }

        byte[] out = new byte[dataCodewords + blocks * ecPerBlock];
        int p = 0;
        for (int i = 0; i < dataPerBlock; i++) {
            for (int b = 0; b < blocks; b++) out[p++] = dataBlocks[b][i];
        }
        for (int i = 0; i < ecPerBlock; i++) {
            for (int b = 0; b < blocks; b++) out[p++] = ecBlocks[b][i];
        }
        return out;
    }

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return EXP[LOG[a] + LOG[b]];
    }

    private static byte[] reedSolomon(byte[] data, int ecCount) {
        int[] gen = new int[ecCount];
        gen[ecCount - 1] = 1;
        int root = 1;
        for (int i = 0; i < ecCount; i++) {
            for (int j = 0; j < ecCount; j++) {
                gen[j] = gfMul(gen[j], root);
                if (j + 1 < ecCount) gen[j] ^= gen[j + 1];
            }
            root = gfMul(root, 2);
        }
        int[] rem = new int[ecCount];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecCount - 1);
            rem[ecCount - 1] = 0;
            for (int i = 0; i < ecCount; i++) {
                rem[i] ^= gfMul(gen[i], factor);
            }
        }
        byte[] out = new byte[ecCount];
        for (int i = 0; i < ecCount; i++) out[i] = (byte) rem[i];
        return out;
    }

    // ------------------------------------------------------------------ patterns

    private void drawFunctionPatterns() {
        for (int i = 0; i < size; i++) {
            setFunction(6, i, i % 2 == 0);
            setFunction(i, 6, i % 2 == 0);
        }
        finder(3, 3);
        finder(size - 4, 3);
        finder(3, size - 4);

        int[] centers = ALIGN[version - 1];
        for (int r : centers) {
            for (int c : centers) {
                if ((r == 6 && c == 6) || (r == 6 && c == size - 7) || (r == size - 7 && c == 6)) continue;
                alignment(r, c);
            }
        }
        setFunction(8, size - 8, true); // dark module

        drawFormat(0);
    }

    private void finder(int row, int col) {
        for (int dr = -4; dr <= 4; dr++) {
            for (int dc = -4; dc <= 4; dc++) {
                int r = row + dr;
                int c = col + dc;
                if (r < 0 || r >= size || c < 0 || c >= size) continue;
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunction(r, c, dist != 2 && dist != 4);
            }
        }
    }

    private void alignment(int row, int col) {
        for (int dr = -2; dr <= 2; dr++) {
            for (int dc = -2; dc <= 2; dc++) {
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunction(row + dr, col + dc, dist != 1);
            }
        }
    }

    private void drawFormat(int mask) {
        int data = (0b01 << 3) | mask; // EC level L = 01
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) setFunction(8, i, bit(bits, 14 - i));
        setFunction(8, 7, bit(bits, 8));
        setFunction(8, 8, bit(bits, 7));
        setFunction(7, 8, bit(bits, 6));
        for (int i = 9; i < 15; i++) setFunction(14 - i, 8, bit(bits, 14 - i));

        for (int i = 0; i < 8; i++) setFunction(size - 1 - i, 8, bit(bits, 14 - i));
        for (int i = 8; i < 15; i++) setFunction(8, size - 15 + i, bit(bits, 14 - i));
    }

    private static boolean bit(int value, int index) {
        return ((value >>> index) & 1) != 0;
    }

    private void setFunction(int row, int col, boolean dark) {
        if (row < 0 || row >= size || col < 0 || col >= size) return;
        modules[row][col] = dark;
        reserved[row][col] = true;
    }

    // ------------------------------------------------------------------ data placement

    private void drawCodewords(byte[] codewords) {
        int bitIndex = 0;
        int total = codewords.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int col = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int row = upward ? size - 1 - vert : vert;
                    if (!reserved[row][col] && bitIndex < total) {
                        modules[row][col] = bit((codewords[bitIndex >>> 3] & 0xFF), 7 - (bitIndex & 7));
                        bitIndex++;
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ masking

    private void applyBestMask() {
        int best = 0;
        int bestPenalty = Integer.MAX_VALUE;
        boolean[][] bestModules = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] copy = copyOf(modules);
            applyMask(copy, mask);
            drawFormatOn(copy, mask);
            int penalty = penalty(copy);
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                best = mask;
                bestModules = copy;
            }
        }
        for (int r = 0; r < size; r++) System.arraycopy(bestModules[r], 0, modules[r], 0, size);
        drawFormatOn(modules, best);
    }

    private void drawFormatOn(boolean[][] m, int mask) {
        int data = (0b01 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) m[8][i] = bit(bits, 14 - i);
        m[8][7] = bit(bits, 8);
        m[8][8] = bit(bits, 7);
        m[7][8] = bit(bits, 6);
        for (int i = 9; i < 15; i++) m[14 - i][8] = bit(bits, 14 - i);
        for (int i = 0; i < 8; i++) m[size - 1 - i][8] = bit(bits, 14 - i);
        for (int i = 8; i < 15; i++) m[8][size - 15 + i] = bit(bits, 14 - i);
        m[size - 8][8] = true;
    }

    private void applyMask(boolean[][] m, int mask) {
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (reserved[r][c]) continue;
                boolean invert;
                switch (mask) {
                    case 0: invert = (r + c) % 2 == 0; break;
                    case 1: invert = r % 2 == 0; break;
                    case 2: invert = c % 3 == 0; break;
                    case 3: invert = (r + c) % 3 == 0; break;
                    case 4: invert = (r / 2 + c / 3) % 2 == 0; break;
                    case 5: invert = (r * c) % 2 + (r * c) % 3 == 0; break;
                    case 6: invert = ((r * c) % 2 + (r * c) % 3) % 2 == 0; break;
                    default: invert = ((r + c) % 2 + (r * c) % 3) % 2 == 0; break;
                }
                if (invert) m[r][c] = !m[r][c];
            }
        }
    }

    private int penalty(boolean[][] m) {
        int score = 0;
        for (int r = 0; r < size; r++) {
            int run = 1;
            for (int c = 1; c < size; c++) {
                if (m[r][c] == m[r][c - 1]) {
                    run++;
                } else {
                    if (run >= 5) score += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) score += 3 + (run - 5);
        }
        for (int c = 0; c < size; c++) {
            int run = 1;
            for (int r = 1; r < size; r++) {
                if (m[r][c] == m[r - 1][c]) {
                    run++;
                } else {
                    if (run >= 5) score += 3 + (run - 5);
                    run = 1;
                }
            }
            if (run >= 5) score += 3 + (run - 5);
        }
        for (int r = 0; r < size - 1; r++) {
            for (int c = 0; c < size - 1; c++) {
                boolean v = m[r][c];
                if (v == m[r][c + 1] && v == m[r + 1][c] && v == m[r + 1][c + 1]) score += 3;
            }
        }
        int[] pattern = {1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0};
        for (int r = 0; r < size; r++) {
            for (int c = 0; c + 11 <= size; c++) {
                if (matches(m, r, c, true, pattern) || matches(m, r, c, true, reverse(pattern))) score += 40;
            }
        }
        for (int c = 0; c < size; c++) {
            for (int r = 0; r + 11 <= size; r++) {
                if (matches(m, r, c, false, pattern) || matches(m, r, c, false, reverse(pattern))) score += 40;
            }
        }
        int dark = 0;
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) if (m[r][c]) dark++;
        }
        int total = size * size;
        int k = (Math.abs(dark * 20 - total * 10) + total - 1) / total - 1;
        if (k > 0) score += k * 10;
        return score;
    }

    private static int[] reverse(int[] a) {
        int[] out = new int[a.length];
        for (int i = 0; i < a.length; i++) out[i] = a[a.length - 1 - i];
        return out;
    }

    private static boolean matches(boolean[][] m, int r, int c, boolean horizontal, int[] pattern) {
        for (int i = 0; i < pattern.length; i++) {
            boolean want = pattern[i] == 1;
            boolean got = horizontal ? m[r][c + i] : m[r + i][c];
            if (want != got) return false;
        }
        return true;
    }

    private static boolean[][] copyOf(boolean[][] src) {
        boolean[][] out = new boolean[src.length][src.length];
        for (int i = 0; i < src.length; i++) System.arraycopy(src[i], 0, out[i], 0, src[i].length);
        return out;
    }

    // ------------------------------------------------------------------ bits

    private static final class BitBuffer {
        private final byte[] bytes;
        private int bitLength;

        BitBuffer(int capacityBytes) {
            bytes = new byte[Math.max(16, capacityBytes)];
        }

        void append(int value, int bits) {
            for (int i = bits - 1; i >= 0; i--) {
                int index = bitLength >>> 3;
                if (index >= bytes.length) return;
                if (((value >>> i) & 1) != 0) {
                    bytes[index] |= (byte) (1 << (7 - (bitLength & 7)));
                }
                bitLength++;
            }
        }

        int length() {
            return bitLength;
        }

        byte[] toBytes() {
            return bytes;
        }
    }
}
