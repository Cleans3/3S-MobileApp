package shelftap.server.catalog;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.PageDto;

/** Staff-only (role check is in SecurityConfig). */
@RestController
class DeskTitleController {
    private static final int MAX_SIZE = 50;
    private static final int MAX_QUERY = 100;

    private final DeskTitles titles;

    DeskTitleController(DeskTitles titles) {
        this.titles = titles;
    }

    @GetMapping("/api/desk/titles")
    PageDto<DeskTitles.DeskTitle> search(@RequestParam(defaultValue = "") String q,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || q.length() > MAX_QUERY || (long) page * Math.min(size, MAX_SIZE) > Integer.MAX_VALUE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "page, size or q out of range");
        }
        return titles.search(q.strip(), page, Math.min(size, MAX_SIZE));
    }
}
