package vn.netfashion.commerce.catalog;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
@RequestMapping("/api/products")
public class CatalogController {
    private final CatalogService catalog;

    public CatalogController(CatalogService catalog) { this.catalog = catalog; }

    @GetMapping
    ApiEnvelope<Map<String, Object>> products(
        @RequestParam(required = false, name = "q") String query,
        @RequestParam(required = false) String category,
        @RequestParam(required = false) String size,
        @RequestParam(required = false) String color,
        @RequestParam(required = false) Long minPrice,
        @RequestParam(required = false) Long maxPrice,
        @RequestParam(defaultValue = "false") boolean saleOnly,
        @RequestParam(defaultValue = "false") boolean newOnly,
        @RequestParam(defaultValue = "false") boolean featured,
        @RequestParam(defaultValue = "false") boolean inStockOnly,
        @RequestParam(defaultValue = "featured") String sort,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer pageSize
    ) {
        return ApiEnvelope.ok(catalog.searchStorefront(
            query, category, size, color, minPrice, maxPrice,
            saleOnly, newOnly, featured, inStockOnly, sort, page, pageSize
        ));
    }

    @GetMapping("/{slug}")
    ApiEnvelope<Map<String, Object>> product(@PathVariable String slug) {
        return ApiEnvelope.ok(catalog.product(slug));
    }
}
