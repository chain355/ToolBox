package com.fmsh.einkesl.utils;

/* loaded from: classes.dex */
public class SE0398N {
    private static final int H_RES = 768;
    private static final int V_RES = 552;

    public static void swap_pic_n02(byte[] bArr, byte[] bArr2) {
        int i;
        int i2 = 0;
        while (true) {
            if (i2 >= 276) {
                break;
            }
            int i3 = (275 - i2) * 96;
            for (int i4 = 0; i4 < 96; i4++) {
                bArr[(i2 * 96) + i4] = bArr2[i3 + i4];
            }
            i2++;
        }
        for (i = 276; i < V_RES; i++) {
            int i5 = 96 * i;
            for (int i6 = 0; i6 < 96; i6++) {
                int i7 = i5 + i6;
                bArr[i7] = bArr2[i7];
            }
        }
    }

    public static byte[] swapPic4(byte[] bArr, byte[] bArr2) {
        int i = 138;
        while (true) {
            if (i > 275) {
                break;
            }
            int i2 = (551 - (i * 2)) * 192;
            for (int i3 = 0; i3 < 192; i3++) {
                bArr[i2 + i3] = bArr2[(i * 192) + i3];
            }
            i++;
        }
        for (int i4 = 276; i4 <= 413; i4++) {
            int i5 = (i4 - 276) * 2 * 192;
            for (int i6 = 0; i6 < 192; i6++) {
                bArr[i5 + i6] = bArr2[(i4 * 192) + i6];
            }
        }
        for (int i7 = 0; i7 <= 137; i7++) {
            int i8 = ((551 - (i7 * 2)) - 276) * 192;
            for (int i9 = 0; i9 < 192; i9++) {
                bArr[i8 + i9] = bArr2[(i7 * 192) + i9];
            }
        }
        for (int i10 = 414; i10 <= 551; i10++) {
            int i11 = (((i10 - 276) * 2) - 276) * 192;
            for (int i12 = 0; i12 < 192; i12++) {
                bArr[i11 + i12] = bArr2[(i10 * 192) + i12];
            }
        }
        return bArr;
    }

    public static byte[] swap_pic_n01(byte[] bArr, byte[] bArr2) {
        byte[] bArr3 = new byte[52992];
        byte[] bArr4 = new byte[52992];
        int i = 138;
        while (true) {
            if (i > 275) {
                break;
            }
            int i2 = (551 - (i * 2)) * 192;
            for (int i3 = 0; i3 < 192; i3++) {
                bArr3[i2 + i3] = bArr2[(i * 192) + i3];
            }
            i++;
        }
        for (int i4 = 276; i4 <= 413; i4++) {
            int i5 = (i4 - 276) * 2 * 192;
            for (int i6 = 0; i6 < 192; i6++) {
                bArr3[i5 + i6] = bArr2[(i4 * 192) + i6];
            }
        }
        for (int i7 = 0; i7 <= 137; i7++) {
            int i8 = ((551 - (i7 * 2)) - 276) * 192;
            for (int i9 = 0; i9 < 192; i9++) {
                bArr4[i8 + i9] = bArr2[(i7 * 192) + i9];
            }
        }
        for (int i10 = 414; i10 <= 551; i10++) {
            int i11 = (((i10 - 276) * 2) - 276) * 192;
            for (int i12 = 0; i12 < 192; i12++) {
                bArr4[i11 + i12] = bArr2[(i10 * 192) + i12];
            }
        }
        System.arraycopy(bArr3, 0, bArr, 0, 52992);
        System.arraycopy(bArr4, 0, bArr, 52992, 52992);
        return bArr;
    }
}
