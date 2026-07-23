import java.nio.file.Files;
import java.nio.file.Path;
import org.erdtman.jcs.JsonCanonicalizer;

public final class JcsCanonicalize {
    private JcsCanonicalize() {}

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2) {
            throw new IllegalArgumentException("input and output paths are required");
        }
        byte[] input = Files.readAllBytes(Path.of(arguments[0]));
        byte[] canonical = new JsonCanonicalizer(input).getEncodedUTF8();
        Files.write(Path.of(arguments[1]), canonical);
    }
}
