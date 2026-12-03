import com.android.apksig.ApkVerifier;
import java.io.File;

/** Verify both the APK's signature and its detached v4 sidecar. */
public final class VerifyApkV4 {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("APK e assinatura v4 necessários");
        ApkVerifier.Result result = new ApkVerifier.Builder(new File(args[0]))
                .setV4SignatureFile(new File(args[1])).build().verify();
        if (!result.isVerified() || !result.isVerifiedUsingV4Scheme())
            throw new IllegalStateException("Assinatura v4 inválida");
    }
}
