package shelftap.server.dev;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Dev profile only: the books "on the shelf", so the simulated scanner can offer them. A real scanner reads the code off
 * the book itself, so production has no such list.
 */
@Profile("dev")
@RestController
@RequestMapping("/api/dev/books")
class DevBookController {
    record Book(String tagId, String barcode, String title, String status) {
    }

    private final JdbcClient jdbc;

    DevBookController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Book> books() {
        return jdbc.sql("select c.tag_id, c.barcode, t.title, c.status from copy c join title t on t.id = c.title_id "
                        + "order by c.barcode limit 2000")
                .query((rs, n) -> new Book(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .list();
    }
}
