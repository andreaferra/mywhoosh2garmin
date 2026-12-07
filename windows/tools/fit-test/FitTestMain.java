import com.mywhoosh2garmin.win.fit.FitFileProcessor;

import java.nio.file.Files;
import java.nio.file.Path;

/** Harness JVM: esegue il vero FitFileProcessor (Java) e stampa l'esito, stesso formato del TestMain Kotlin. */
public class FitTestMain {
    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]);
        Path outDir = Files.createDirectories(Path.of(args[1]));
        // qui si testa solo il fix; lo spoofer ha i suoi test
        FitFileProcessor.ProcessResult r = new FitFileProcessor(false).process(Files.readAllBytes(input));
        Path out = outDir.resolve("fixed_" + input.getFileName());
        Files.write(out, r.bytes());
        System.out.println("modified=" + r.modified());
        System.out.println("avgPower=" + r.avgPower());
        System.out.println("avgHr=" + r.avgHeartRate());
        System.out.println("records=" + r.recordsProcessed());
        System.out.println("out=" + out.toAbsolutePath());
        r.notes().forEach(n -> System.out.println("note=" + n));
    }
}
