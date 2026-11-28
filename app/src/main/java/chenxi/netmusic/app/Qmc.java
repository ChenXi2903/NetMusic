package chenxi.netmusic.app;

import java.io.File;

/**
 * QQ Music private containers (qmc0 / qmc3 / qmcflac / qmcogg / mflac / mgg).
 *
 * The stream cipher is not documented and differs between player revisions. Decoding a file with a
 * wrong key produces noise that still "plays", so nothing is written unless a layout is verified:
 * this class currently reports every input as unsupported and the caller drops the file.
 */
public final class Qmc {

    private Qmc() { }

    /** @return null when the file cannot be converted. */
    public static File decrypt(File src, File dir, String baseName) {
        return null;
    }
}
