package one.gentoober.privmsg;

import java.security.NoSuchAlgorithmException;

/** Tor specification vectors and an absent-provider compatibility case. */
public final class OnionAddressTest {
    private static final String[] VECTORS = {
        "pg6mmjiyjmcrsslvykfwnntlaru7p5svn6y2ymmju6nubxndf4pscryd.onion",
        "sp3k262uwy4r2k3ycr5awluarykdpag6a7y33jxop4cs2lu5uz5sseqd.onion",
        "xa4r2iadxm55fbnqgwwi5mymqdcofiu3w6rpbtqn7b2dyn7mgwj64jyd.onion"
    };
    private static void require(boolean condition) { if (!condition) throw new AssertionError("invalid onion validation"); }
    public static void main(String[] args) {
        for (String address : VECTORS) require(OnionAddress.valid(address));
        String address=VECTORS[0];
        String badChecksum=address.substring(0, 53)+(address.charAt(53)=='a' ? 'b' : 'a')+address.substring(54);
        String badKey=(address.charAt(0)=='a' ? 'b' : 'a')+address.substring(1);
        require(!OnionAddress.valid(badChecksum));
        require(!OnionAddress.valid(badKey));
        OnionAddress.DigestSource absent=() -> { throw new NoSuchAlgorithmException(); };
        require(OnionAddress.valid(address, absent));
        require(OnionAddress.valid(badChecksum, absent)); // only Tor can check this fallback
        for (String invalid : new String[]{null, "", "example.com", "127.0.0.1", address.toUpperCase(),
                address.substring(0, 55)+"a.onion", address.substring(0, 53)+"8"+address.substring(54),
                address+".example", address.substring(0, 55)+".onion"}) {
            require(!OnionAddress.valid(invalid));
            require(!OnionAddress.valid(invalid, absent));
        }
        System.out.println("PASS: vetores onion v3, checksum adulterado, sintaxe e ausência de SHA3");
    }
}
