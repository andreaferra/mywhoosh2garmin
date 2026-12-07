import com.mywhoosh2garmin.processor.FitDeviceSpoofer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Uso: java SpoofCli input.fit output.fit  → stampa "changed=<bool> reason=<...>" */
public class SpoofCli {
    public static void main(String[] args) throws Exception {
        byte[] in = Files.readAllBytes(Path.of(args[0]));
        FitDeviceSpoofer.Result r = FitDeviceSpoofer.spoof(in, FitDeviceSpoofer.PRODUCT_EDGE_840);
        Files.write(Path.of(args[1]), r.bytes);
        System.out.println("changed=" + r.changed + " reason=" + r.reason);
    }
}
