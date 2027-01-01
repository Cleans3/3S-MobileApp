package shelftap.desktop.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Guards the flat-UI rule: no CSS or FXML resource may use gradients or ladder(). */
class NoGradientStyleTest {
    private static final Path UI_RESOURCES = Path.of("src/main/resources/shelftap/desktop/ui");

    @Test
    void noCssOrFxmlUsesGradientOrLadder() throws IOException {
        List<Path> checked = new ArrayList<>();
        try (Stream<Path> files = Files.walk(UI_RESOURCES)) {
            for (Path p : files.filter(Files::isRegularFile).toList()) {
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.endsWith(".css") && !name.endsWith(".fxml")) {
                    continue;
                }
                checked.add(p);
                String content = Files.readString(p, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                assertFalse(content.contains("gradient"), p + " must not contain 'gradient'");
                assertFalse(content.contains("ladder("), p + " must not contain 'ladder('");
            }
        }
        assertTrue(checked.size() >= 10, "expected to check app.css and all FXMLs, checked " + checked.size());
    }
}
