package vn.netfashion.commerce.catalog;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.CsvExportHelper;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.media.MediaStorageService;

@Service
public class CatalogService {
    private static final Duration NEW_PRODUCT_WINDOW = Duration.ofDays(30);
    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<MediaStorageService> mediaStorageProvider;

    public CatalogService(JdbcClient jdbc) {
        this(jdbc, new ObjectMapper(), null);
    }

    @Autowired
    public CatalogService(
        JdbcClient jdbc,
        ObjectMapper objectMapper,
        ObjectProvider<MediaStorageService> mediaStorageProvider
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.mediaStorageProvider = mediaStorageProvider;
    }

    @Cacheable(cacheNames = "catalog", key = "'active'")
    public List<Map<String, Object>> products() {
        return loadProducts(false);
    }

    public List<Map<String, Object>> adminProducts() {
        return loadProducts(true);
    }

    public Map<String, Object> adminProductsPaged(String search, String status, String category, int limit, int offset) {
        List<Map<String, Object>> all = loadProducts(true);
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        statusCounts.put("all", (long) all.size());
        statusCounts.put("draft", all.stream().filter(p -> "draft".equals(p.get("status"))).count());
        statusCounts.put("active", all.stream().filter(p -> "active".equals(p.get("status"))).count());
        statusCounts.put("discontinued", all.stream().filter(p -> "discontinued".equals(p.get("status"))).count());
        statusCounts.put("archived", all.stream().filter(p -> "archived".equals(p.get("status"))).count());

        List<Map<String, Object>> filtered = filterAdminProducts(all, search, status, category);
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        int safeOffset = Math.max(offset, 0);
        int end = Math.min(filtered.size(), safeOffset + safeLimit);
        List<Map<String, Object>> pageItems = safeOffset >= filtered.size() ? List.of() : filtered.subList(safeOffset, end);

        return Maps.of(
            "items", pageItems,
            "total", filtered.size(),
            "limit", safeLimit,
            "offset", safeOffset,
            "hasMore", end < filtered.size(),
            "statusCounts", statusCounts
        );
    }

    public byte[] exportAdminProductsCsv(String search, String status, String category) {
        List<Map<String, Object>> filtered = filterAdminProducts(loadProducts(true), search, status, category);
        List<List<Object>> rows = filtered.stream().limit(CsvExportHelper.MAX_EXPORT_ROWS).map(product -> {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> variants = (List<Map<String, Object>>) product.getOrDefault("variants", List.of());
            long minPrice = variants.stream().mapToLong(v -> ((Number) v.get("priceCents")).longValue()).min().orElse(0L);
            long maxPrice = variants.stream().mapToLong(v -> ((Number) v.get("priceCents")).longValue()).max().orElse(0L);
            int totalAtp = variants.stream().mapToInt(v -> ((Number) v.get("available")).intValue()).sum();
            String skus = variants.stream().map(v -> String.valueOf(v.get("sku"))).reduce((a, b) -> a + "; " + b).orElse("");
            return List.<Object>of(
                product.get("id"),
                product.get("slug"),
                product.get("name"),
                product.get("category"),
                product.get("status"),
                Boolean.TRUE.equals(product.get("featured")) ? "Có" : "Không",
                variants.size(),
                minPrice,
                maxPrice,
                totalAtp,
                skus,
                product.get("publishedAt") == null ? "" : product.get("publishedAt")
            );
        }).toList();
        return CsvExportHelper.buildCsv(
            List.of("Mã SP", "Slug", "Tên sản phẩm", "Danh mục", "Trạng thái", "Nổi bật", "Số phiên bản", "Giá thấp nhất", "Giá cao nhất", "Tổng khả dụng (ATP)", "Danh sách SKU", "Ngày công bố"),
            rows
        );
    }

    private List<Map<String, Object>> filterAdminProducts(List<Map<String, Object>> all, String search, String status, String category) {
        String normSearch = search == null || search.isBlank() ? null : normalizeText(search);
        String normStatus = status == null || status.isBlank() ? null : status.trim().toLowerCase(Locale.ROOT);
        String normCat = category == null || category.isBlank() ? null : normalizeText(category);
        return all.stream().filter(p -> {
            if (normStatus != null && !normStatus.equals(String.valueOf(p.get("status")))) return false;
            if (normCat != null) {
                String catName = normalizeText(String.valueOf(p.get("category")));
                String catSlug = normalizeText(String.valueOf(p.get("categorySlug")));
                if (!normCat.equals(catName) && !normCat.equals(catSlug)) return false;
            }
            if (normSearch == null) return true;
            StringBuilder haystack = new StringBuilder();
            haystack.append(p.get("name")).append(' ')
                .append(p.get("slug")).append(' ')
                .append(p.get("subtitle")).append(' ')
                .append(p.get("material"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> variants = (List<Map<String, Object>>) p.getOrDefault("variants", List.of());
            for (Map<String, Object> v : variants) {
                haystack.append(' ').append(v.get("sku")).append(' ').append(v.get("color")).append(' ').append(v.get("size"));
            }
            return normalizeText(haystack.toString()).contains(normSearch);
        }).toList();
    }

    public Map<String, Object> searchStorefront(
        String query,
        String category,
        String size,
        String color,
        Long minPrice,
        Long maxPrice,
        boolean saleOnly,
        boolean newOnly,
        boolean featuredOnly,
        boolean inStockOnly,
        String sort,
        Integer page,
        Integer pageSize
    ) {
        List<Map<String, Object>> active = products();
        Map<String, Object> facets = buildFacets(active);
        String normQuery = query == null || query.isBlank() ? null : normalizeText(query);
        String normCategory = category == null || category.isBlank() ? null : normalizeText(category);
        String normSize = size == null || size.isBlank() ? null : size.trim().toLowerCase(Locale.ROOT);
        String normColor = color == null || color.isBlank() ? null : normalizeText(color);
        boolean hasVariantFilter = normSize != null || normColor != null || minPrice != null || maxPrice != null || saleOnly || inStockOnly;

        List<Map<String, Object>> matched = active.stream().filter(product -> {
            if (featuredOnly && !Boolean.TRUE.equals(product.get("featured"))) return false;
            if (newOnly && !Boolean.TRUE.equals(product.get("isNew"))) return false;
            if (normCategory != null) {
                String catName = normalizeText(String.valueOf(product.get("category")));
                String catSlug = normalizeText(String.valueOf(product.get("categorySlug")));
                if (!normCategory.equals(catName) && !normCategory.equals(catSlug)) return false;
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> variants = (List<Map<String, Object>>) product.getOrDefault("variants", List.of());
            if (normQuery != null) {
                StringBuilder text = new StringBuilder()
                    .append(product.get("name")).append(' ')
                    .append(product.get("subtitle")).append(' ')
                    .append(product.get("description")).append(' ')
                    .append(product.get("material")).append(' ')
                    .append(product.get("category"));
                for (Map<String, Object> v : variants) {
                    text.append(' ').append(v.get("sku")).append(' ').append(v.get("color"));
                }
                if (!normalizeText(text.toString()).contains(normQuery)) return false;
            }
            if (!hasVariantFilter) return true;
            // Simultaneous single-variant satisfaction: at least one active variant must satisfy ALL selected criteria at once!
            return variants.stream().anyMatch(v -> variantMatches(v, normSize, normColor, minPrice, maxPrice, saleOnly, inStockOnly));
        }).toList();

        Comparator<Map<String, Object>> comparator = switch (sort == null ? "featured" : sort.trim().toLowerCase(Locale.ROOT)) {
            case "newest", "moi-nhat" -> Comparator
                .comparing((Map<String, Object> p) -> numberVal(p.get("publishedAtEpoch")), Comparator.reverseOrder())
                .thenComparing(p -> String.valueOf(p.get("id")));
            case "price_asc", "gia-tang" -> Comparator
                .comparingLong((Map<String, Object> p) -> matchingPrice(p, normSize, normColor, minPrice, maxPrice, saleOnly, inStockOnly, true))
                .thenComparing(p -> String.valueOf(p.get("id")));
            case "price_desc", "gia-giam" -> Comparator
                .comparingLong((Map<String, Object> p) -> matchingPrice(p, normSize, normColor, minPrice, maxPrice, saleOnly, inStockOnly, false))
                .reversed()
                .thenComparing(p -> String.valueOf(p.get("id")));
            case "rating_desc", "danh-gia" -> Comparator
                .comparingDouble((Map<String, Object> p) -> p.get("rating") instanceof Number n ? n.doubleValue() : -1.0)
                .reversed()
                .thenComparing((Map<String, Object> p) -> numberVal(p.get("reviewCount")), Comparator.reverseOrder());
            default -> Comparator
                .comparing((Map<String, Object> p) -> Boolean.TRUE.equals(p.get("featured")), Comparator.reverseOrder())
                .thenComparing((Map<String, Object> p) -> numberVal(p.get("publishedAtEpoch")), Comparator.reverseOrder());
        };

        List<Map<String, Object>> sorted = matched.stream().sorted(comparator).toList();
        int total = sorted.size();
        List<Map<String, Object>> pageItems = sorted;
        int currentPage = page == null || page < 1 ? 1 : page;
        int sizeVal = pageSize == null || pageSize < 1 ? total : Math.min(pageSize, 100);
        if (page != null || pageSize != null) {
            int offset = (currentPage - 1) * Math.max(sizeVal, 1);
            int end = Math.min(total, offset + Math.max(sizeVal, 1));
            pageItems = offset >= total ? List.of() : sorted.subList(offset, end);
        }

        return Maps.of(
            "items", pageItems,
            "total", total,
            "page", currentPage,
            "pageSize", sizeVal,
            "facets", facets
        );
    }

    private boolean variantMatches(
        Map<String, Object> v,
        String normSize,
        String normColor,
        Long minPrice,
        Long maxPrice,
        boolean saleOnly,
        boolean inStockOnly
    ) {
        if (normSize != null && !normSize.equals(String.valueOf(v.get("size")).trim().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (normColor != null && !normColor.equals(normalizeText(String.valueOf(v.get("color"))))) {
            return false;
        }
        long price = numberVal(v.get("priceCents"));
        if (minPrice != null && price < minPrice) return false;
        if (maxPrice != null && price > maxPrice) return false;
        if (saleOnly) {
            Object compareObj = v.get("compareAtPriceCents");
            if (!(compareObj instanceof Number c) || c.longValue() <= price) return false;
        }
        if (inStockOnly && numberVal(v.get("available")) <= 0) {
            return false;
        }
        return true;
    }

    private long matchingPrice(
        Map<String, Object> product,
        String normSize,
        String normColor,
        Long minPrice,
        Long maxPrice,
        boolean saleOnly,
        boolean inStockOnly,
        boolean min
    ) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> variants = (List<Map<String, Object>>) product.getOrDefault("variants", List.of());
        List<Map<String, Object>> filtered = variants.stream()
            .filter(v -> variantMatches(v, normSize, normColor, minPrice, maxPrice, saleOnly, inStockOnly))
            .toList();
        List<Map<String, Object>> pool = filtered.isEmpty() ? variants : filtered;
        if (min) return pool.stream().mapToLong(v -> numberVal(v.get("priceCents"))).min().orElse(0L);
        return pool.stream().mapToLong(v -> numberVal(v.get("priceCents"))).max().orElse(0L);
    }

    private Map<String, Object> buildFacets(List<Map<String, Object>> active) {
        Map<String, Map<String, Object>> categoryMap = new LinkedHashMap<>();
        Map<String, Integer> sizeCounts = new LinkedHashMap<>();
        Map<String, Map<String, Object>> colorMap = new LinkedHashMap<>();
        long minPrice = Long.MAX_VALUE;
        long maxPrice = 0L;

        for (Map<String, Object> p : active) {
            String catSlug = String.valueOf(p.get("categorySlug"));
            String catName = String.valueOf(p.get("category"));
            categoryMap.compute(catSlug, (k, existing) -> {
                if (existing == null) return Maps.of("slug", catSlug, "name", catName, "count", 1);
                existing.put("count", ((Number) existing.get("count")).intValue() + 1);
                return existing;
            });

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> variants = (List<Map<String, Object>>) p.getOrDefault("variants", List.of());
            Set<String> seenSizesInProduct = new LinkedHashSet<>();
            Set<String> seenColorsInProduct = new LinkedHashSet<>();
            for (Map<String, Object> v : variants) {
                long price = numberVal(v.get("priceCents"));
                minPrice = Math.min(minPrice, price);
                maxPrice = Math.max(maxPrice, price);
                int avail = (int) numberVal(v.get("available"));
                if (avail > 0) {
                    String sz = String.valueOf(v.get("size"));
                    if (seenSizesInProduct.add(sz)) {
                        sizeCounts.merge(sz, 1, Integer::sum);
                    }
                }
                String clr = String.valueOf(v.get("color"));
                String hex = String.valueOf(v.get("colorHex"));
                if (seenColorsInProduct.add(clr.toLowerCase(Locale.ROOT))) {
                    colorMap.compute(clr.toLowerCase(Locale.ROOT), (k, existing) -> {
                        if (existing == null) return Maps.of("name", clr, "hex", hex, "count", 1);
                        existing.put("count", ((Number) existing.get("count")).intValue() + 1);
                        return existing;
                    });
                }
            }
        }
        List<Map<String, Object>> sizes = sizeCounts.entrySet().stream()
            .map(e -> Maps.of("value", e.getKey(), "count", e.getValue()))
            .toList();
        return Maps.of(
            "categories", List.copyOf(categoryMap.values()),
            "sizes", sizes,
            "colors", List.copyOf(colorMap.values()),
            "priceRange", Maps.of("minCents", minPrice == Long.MAX_VALUE ? 0 : minPrice, "maxCents", maxPrice)
        );
    }

    /** Recommendations must see current available stock, bypassing the catalog cache. */
    public List<Map<String, Object>> recommendationProducts() {
        return loadProducts(false);
    }

    public Map<String, Object> adminOptions() {
        List<Map<String, Object>> categories = jdbc.sql("""
            select id,slug,name,parent_id,sort_order from categories
            where status='active' order by sort_order,name
            """).query((rs, rowNumber) -> Maps.of(
                "id", rs.getString("id"),
                "slug", rs.getString("slug"),
                "name", rs.getString("name"),
                "parentId", rs.getString("parent_id"),
                "sortOrder", rs.getInt("sort_order")
            )).list();
        List<Map<String, Object>> warehouses = jdbc.sql("""
            select id,code,name,address from warehouses
            where status='active' order by code
            """).query((rs, rowNumber) -> Maps.of(
                "id", rs.getString("id"),
                "code", rs.getString("code"),
                "name", rs.getString("name"),
                "address", rs.getString("address")
            )).list();
        return Maps.of("categories", categories, "warehouses", warehouses);
    }

    private List<Map<String, Object>> loadProducts(boolean includeDrafts) {
        String statusWhere = includeDrafts ? "p.status in ('draft','active','discontinued','archived')" : "p.status='active'";
        String variantFilter = includeDrafts ? "true" : "pv.status='active'";
        List<ProductRow> rows = jdbc.sql("""
            select p.id,p.slug,p.name,p.subtitle,p.description,p.material,p.featured,p.status,
                   p.published_at,p.care_instructions,p.fit_notes,p.model_info,p.measurements_json,
                   p.size_guide_json,p.discontinued_at,p.discontinued_reason,
                   c.id category_id,coalesce(c.slug,'nu') category_slug,coalesce(c.name,'Nữ') category_name
            from products p
            left join product_categories pc on pc.product_id=p.id and pc.is_primary=true
            left join categories c on c.id=pc.category_id
            where %s
            order by p.featured desc,p.published_at desc nulls last,p.created_at desc
            """.formatted(statusWhere)).query(this::productRow).list();

        Map<String, ReviewStats> reviewStats = new LinkedHashMap<>();
        jdbc.sql("""
            select product_id, count(*) cnt, avg(rating)::double precision avg_rating
            from product_reviews
            where status='published'
            group by product_id
            """).query((rs, rowNum) -> {
                long cnt = rs.getLong("cnt");
                Double avg = rs.getObject("avg_rating") == null ? null : Math.round(rs.getDouble("avg_rating") * 10.0) / 10.0;
                reviewStats.put(rs.getString("product_id"), new ReviewStats(avg, (int) cnt));
                return 1;
            }).list();

        Map<String, List<Map<String, Object>>> mediaByProduct = new LinkedHashMap<>();
        jdbc.sql("""
            select id,product_id,variant_id,color,storage_key,public_url,media_type,alt_text,sort_order,is_primary
            from product_media
            order by product_id, is_primary desc, sort_order asc, created_at asc, id asc
            """).query((rs, rowNum) -> {
                String url = rs.getString("public_url");
                boolean sprite = "/product-atlas.png".equals(url) || "/catalog-atlas-v2.png".equals(url);
                mediaByProduct.computeIfAbsent(rs.getString("product_id"), ignored -> new ArrayList<>()).add(Maps.of(
                    "id", rs.getString("id"),
                    "variantId", rs.getString("variant_id"),
                    "color", rs.getString("color"),
                    "storageKey", rs.getString("storage_key"),
                    "url", url,
                    "mediaType", rs.getString("media_type"),
                    "altText", rs.getString("alt_text"),
                    "sortOrder", rs.getInt("sort_order"),
                    "isPrimary", rs.getBoolean("is_primary"),
                    "isAtlasSprite", sprite
                ));
                return 1;
            }).list();

        Map<String, List<Map<String, Object>>> variants = new LinkedHashMap<>();
        jdbc.sql("""
            select pv.id,pv.product_id,pv.sku,pv.barcode,pv.size,pv.color,pv.color_hex,pv.price_cents,
                   pv.compare_at_price_cents,pv.cost_cents,pv.weight_grams,pv.status,
                   coalesce(sum(case when w.id is not null then greatest(ii.on_hand-ii.reserved-ii.safety_stock,0) else 0 end),0) available,
                   coalesce(sum(case when w.id is not null then ii.on_hand else 0 end),0) on_hand,
                   coalesce(sum(case when w.id is not null then ii.reserved else 0 end),0) reserved,
                   coalesce(sum(case when w.id is not null then ii.safety_stock else 0 end),0) safety_stock
            from product_variants pv
            left join inventory_items ii on ii.variant_id=pv.id
            left join warehouses w on w.id=ii.warehouse_id and w.status='active'
            where %s
            group by pv.id
            order by pv.product_id, pv.color, pv.price_cents, pv.size
            """.formatted(variantFilter)).query((rs, rowNum) -> {
                Map<String, Object> v = Maps.of(
                    "id", rs.getString("id"),
                    "sku", rs.getString("sku"),
                    "size", rs.getString("size"),
                    "color", rs.getString("color"),
                    "colorHex", rs.getString("color_hex"),
                    "priceCents", rs.getLong("price_cents"),
                    "compareAtPriceCents", (Long) rs.getObject("compare_at_price_cents"),
                    "available", rs.getInt("available"),
                    "status", rs.getString("status")
                );
                if (includeDrafts) {
                    v.put("barcode", rs.getString("barcode"));
                    v.put("costCents", rs.getObject("cost_cents"));
                    v.put("weightGrams", rs.getObject("weight_grams"));
                    v.put("onHand", rs.getInt("on_hand"));
                    v.put("reserved", rs.getInt("reserved"));
                    v.put("safetyStock", rs.getInt("safety_stock"));
                }
                variants.computeIfAbsent(rs.getString("product_id"), ignored -> new ArrayList<>()).add(v);
                return 1;
            }).list();

        return rows.stream().map(row -> productMap(
            row,
            variants.getOrDefault(row.id(), List.of()),
            mediaByProduct.getOrDefault(row.id(), List.of()),
            reviewStats.getOrDefault(row.id(), new ReviewStats(null, 0))
        )).toList();
    }

    public Map<String, Object> product(String slug) {
        return products().stream().filter(item -> slug.equals(item.get("slug"))).findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));
    }

    public Map<String, Object> adminProductDetail(String id) {
        Map<String, Object> product = loadProducts(true).stream()
            .filter(item -> id.equals(item.get("id")))
            .findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));

        PublishChecklist checklist = evaluatePublishChecklist(id);
        Map<String, Object> copy = new LinkedHashMap<>(product);
        copy.put("publishChecklist", checklist.toMap());
        copy.put("options", adminOptions());
        return copy;
    }

    public VariantRow variant(String variantId) {
        return jdbc.sql("""
            select pv.id,pv.product_id,pv.sku,pv.size,pv.color,pv.color_hex,pv.price_cents,
                   p.name product_name,p.slug,pm.public_url,
                   coalesce(sum(case when w.id is not null then greatest(ii.on_hand-ii.reserved-ii.safety_stock,0) else 0 end),0) available
            from product_variants pv join products p on p.id=pv.product_id
            left join inventory_items ii on ii.variant_id=pv.id
            left join warehouses w on w.id=ii.warehouse_id and w.status='active'
            left join lateral (select public_url from product_media where product_id=p.id order by is_primary desc,sort_order,created_at limit 1) pm on true
            where pv.id=:id and pv.status='active' and p.status='active'
            group by pv.id,p.name,p.slug,pm.public_url
            """).param("id", variantId).query((rs, rowNum) -> new VariantRow(
                rs.getString("id"), rs.getString("product_id"), rs.getString("sku"), rs.getString("size"),
                rs.getString("color"), rs.getString("color_hex"), rs.getLong("price_cents"),
                rs.getString("product_name"), rs.getString("slug"), rs.getString("public_url"), rs.getInt("available")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "VARIANT_NOT_FOUND", "Biến thể sản phẩm không tồn tại."));
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> createProduct(CreateProduct request) {
        if (jdbc.sql("select exists(select 1 from products where slug=:slug or id=:id)")
            .params(Map.of("slug", request.slug(), "id", request.id())).query(Boolean.class).single()) {
            throw new ApiException(HttpStatus.CONFLICT, "PRODUCT_EXISTS", "Slug hoặc mã sản phẩm đã tồn tại.");
        }
        jdbc.sql("""
            insert into products(id,slug,name,subtitle,description,material,status,featured,published_at)
            values(:id,:slug,:name,:subtitle,:description,:material,:status,:featured,case when :status='active' then now() else null end)
            """).params(Maps.of(
                "id", request.id(), "slug", request.slug(), "name", request.name(), "subtitle", request.subtitle(),
                "description", request.description(), "material", request.material(), "status", request.status(), "featured", request.featured()
            )).update();
        jdbc.sql("insert into product_categories(product_id,category_id,is_primary) values(:productId,:categoryId,true)")
            .params(Map.of("productId", request.id(), "categoryId", request.categoryId())).update();
        jdbc.sql("""
            insert into product_variants(id,product_id,sku,size,color,color_hex,price_cents,compare_at_price_cents,cost_cents,status)
            values(:id,:productId,:sku,:size,:color,:colorHex,:price,:compareAt,:cost,'active')
            """).params(Maps.of(
                "id", request.variantId(), "productId", request.id(), "sku", request.sku(), "size", request.size(),
                "color", request.color(), "colorHex", request.colorHex(), "price", request.priceCents(),
                "compareAt", request.compareAtPriceCents(), "cost", request.costCents()
            )).update();
        if (request.openingStock() > 0) {
            String inventoryId = UUID.randomUUID().toString();
            jdbc.sql("""
                insert into inventory_items(id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point)
                values(:id,:warehouseId,:variantId,:stock,0,:safety,:reorder)
                """).params(Maps.of(
                    "id", inventoryId, "warehouseId", request.warehouseId(), "variantId", request.variantId(),
                    "stock", request.openingStock(), "safety", request.safetyStock(), "reorder", request.reorderPoint()
                )).update();
            jdbc.sql("""
                insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key)
                values(:id,:item,'receipt',:stock,:stock,'product','opening','Tồn đầu kỳ',:key)
                """).params(Map.of("id", UUID.randomUUID().toString(), "item", inventoryId, "stock", request.openingStock(), "key", "opening:" + inventoryId)).update();
        }
        return Maps.of("id", request.id(), "slug", request.slug(), "variantId", request.variantId());
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> createAdminProduct(AdminCreateProduct request, String actorId, String correlationId) {
        String productId = UUID.randomUUID().toString();
        if (jdbc.sql("select exists(select 1 from products where lower(slug)=lower(:slug))")
            .param("slug", request.slug()).query(Boolean.class).single()) {
            throw new ApiException(HttpStatus.CONFLICT, "SLUG_EXISTS", "Slug sản phẩm đã tồn tại.");
        }
        if ("active".equals(request.status())) {
            if (request.categoryId() == null || request.categoryId().isBlank() || request.initialVariant() == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PUBLISH_REQUIREMENTS_UNMET",
                    "Để công bố bán ngay, sản phẩm cần danh mục và ít nhất 1 phiên bản giá bán hợp lệ (hoặc lưu ở trạng thái Nháp rồi bổ sung ảnh trước khi công bố).");
            }
        }
        if (request.initialVariant() != null) {
            String normalizedSku = request.initialVariant().sku().trim().toUpperCase(Locale.ROOT);
            if (Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_variants where upper(sku)=:sku)").param("sku", normalizedSku).query(Boolean.class).single())) {
                throw new ApiException(HttpStatus.CONFLICT, "SKU_EXISTS", "Mã SKU " + normalizedSku + " đã tồn tại.");
            }
        }
        jdbc.sql("""
            insert into products(id,slug,name,subtitle,description,material,status,featured,published_at,care_instructions,fit_notes,model_info,measurements_json,size_guide_json)
            values(:id,:slug,:name,:subtitle,:description,:material,:status,:featured,
              case when :status='active' then now() else null end,
              :care,:fit,:model,cast(:measurements as jsonb),cast(:sizeGuide as jsonb))
            """).params(Maps.of(
                "id", productId, "slug", request.slug().trim(), "name", request.name().trim(), "subtitle", request.subtitle(),
                "description", request.description(), "material", request.material(), "status", request.status(), "featured", request.featured(),
                "care", request.careInstructions(), "fit", request.fitNotes(), "model", request.modelInfo(),
                "measurements", toNullableJson(request.measurements()), "sizeGuide", toNullableJson(request.sizeGuide())
            )).update();
        if (request.categoryId() != null && !request.categoryId().isBlank()) {
            int inserted = jdbc.sql("""
                insert into product_categories(product_id,category_id,is_primary)
                select :productId,id,true from categories where id=:categoryId and status='active'
                """).params(Map.of("productId", productId, "categoryId", request.categoryId())).update();
            if (inserted != 1) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CATEGORY_NOT_FOUND", "Danh mục không khả dụng.");
        }
        String variantId = null;
        if (request.initialVariant() != null) {
            InitialVariant variant = request.initialVariant();
            variantId = UUID.randomUUID().toString();
            jdbc.sql("""
                insert into product_variants(id,product_id,sku,barcode,size,color,color_hex,price_cents,compare_at_price_cents,cost_cents,weight_grams,status)
                values(:id,:productId,:sku,:barcode,:size,:color,:colorHex,:price,:compareAt,:cost,:weight,'active')
                """).params(Maps.of(
                    "id", variantId, "productId", productId, "sku", variant.sku().trim().toUpperCase(Locale.ROOT),
                    "barcode", variant.barcode(), "size", variant.size().trim(),
                    "color", variant.color().trim(), "colorHex", variant.colorHex().trim(),
                    "price", variant.priceCents(), "compareAt", variant.compareAtPriceCents(),
                    "cost", variant.costCents(), "weight", variant.weightGrams()
                )).update();
            String inventoryId = UUID.randomUUID().toString();
            int inventoryInserted = jdbc.sql("""
                insert into inventory_items(id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point)
                select :id,id,:variantId,:stock,0,:safety,:reorder from warehouses where id=:warehouseId and status='active'
                """).params(Map.of(
                    "id", inventoryId, "variantId", variantId, "stock", variant.openingStock(), "safety", variant.safetyStock(),
                    "reorder", variant.reorderPoint(), "warehouseId", variant.warehouseId()
                )).update();
            if (inventoryInserted != 1) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WAREHOUSE_NOT_FOUND", "Kho mở tồn không khả dụng.");
            if (variant.openingStock() > 0) {
                jdbc.sql("""
                    insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key)
                    values(:id,:item,'opening_balance',:stock,:stock,'product',:productId,'Tồn đầu khi tạo sản phẩm',:key)
                    """).params(Map.of(
                        "id", UUID.randomUUID().toString(), "item", inventoryId, "stock", variant.openingStock(),
                        "productId", productId, "key", "product:" + productId + ":opening"
                    )).update();
            }
        }
        writeAudit(actorId, "product.create", productId, null, Maps.of("slug", request.slug(), "status", request.status(), "variantId", variantId), correlationId);
        return Maps.of("id", productId, "slug", request.slug(), "variantId", variantId, "status", request.status());
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> updateAdminProduct(String id, AdminUpdateProduct request, String actorId, String correlationId) {
        String existingSlug = jdbc.sql("select slug from products where id=:id")
            .param("id", id).query(String.class).optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));
        if (!existingSlug.equalsIgnoreCase(request.slug().trim())
            && Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from products where lower(slug)=lower(:slug) and id<>:id)")
                .params(Map.of("slug", request.slug().trim(), "id", id)).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.CONFLICT, "SLUG_EXISTS", "Slug sản phẩm đã tồn tại.");
        }
        jdbc.sql("""
            update products
            set name=:name,slug=:slug,subtitle=:subtitle,description=:description,material=:material,
                featured=:featured,care_instructions=:care,fit_notes=:fit,model_info=:model,
                measurements_json=cast(:measurements as jsonb),size_guide_json=cast(:sizeGuide as jsonb),
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of(
                "id", id,
                "name", request.name().trim(),
                "slug", request.slug().trim(),
                "subtitle", request.subtitle(),
                "description", request.description(),
                "material", request.material(),
                "featured", request.featured(),
                "care", request.careInstructions(),
                "fit", request.fitNotes(),
                "model", request.modelInfo(),
                "measurements", toNullableJson(request.measurements()),
                "sizeGuide", toNullableJson(request.sizeGuide())
            ))
            .update();
        if (request.categoryId() != null && !request.categoryId().isBlank()) {
            Boolean catValid = jdbc.sql("select exists(select 1 from categories where id=:id and status='active')")
                .param("id", request.categoryId()).query(Boolean.class).single();
            if (!Boolean.TRUE.equals(catValid)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "CATEGORY_NOT_FOUND", "Danh mục không khả dụng.");
            }
            jdbc.sql("delete from product_categories where product_id=:id").param("id", id).update();
            jdbc.sql("insert into product_categories(product_id,category_id,is_primary) values(:id,:catId,true)")
                .params(Map.of("id", id, "catId", request.categoryId())).update();
        }
        writeAudit(actorId, "product.update", id, Maps.of("slug", existingSlug), Maps.of("slug", request.slug(), "name", request.name()), correlationId);
        return adminProductDetail(id);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> changeAdminProductStatus(String id, String nextStatusRaw, String reason, String actorId, String correlationId) {
        String nextStatus = nextStatusRaw.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("draft", "active", "discontinued", "archived").contains(nextStatus)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PRODUCT_STATUS_INVALID", "Trạng thái sản phẩm không hợp lệ.");
        }
        String beforeStatus = jdbc.sql("select status from products where id=:id")
            .param("id", id).query(String.class).optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));

        if ("active".equals(nextStatus)) {
            PublishChecklist checklist = evaluatePublishChecklist(id);
            if (!checklist.readyToPublish()) {
                throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PUBLISH_REQUIREMENTS_UNMET",
                    "Chưa đủ điều kiện công bố bán: " + String.join("; ", checklist.missingItems()),
                    checklist.toMap()
                );
            }
        }
        if ("discontinued".equals(nextStatus) && (reason == null || reason.isBlank())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "REASON_REQUIRED", "Vui lòng nêu lý do khi ngừng kinh doanh sản phẩm.");
        }

        jdbc.sql("""
            update products
            set status=:status,
                published_at=case when :status='active' then coalesce(published_at,now()) else published_at end,
                discontinued_at=case when :status='discontinued' then now() when :status='active' then null else discontinued_at end,
                discontinued_reason=case when :status='discontinued' then :reason when :status='active' then null else discontinued_reason end,
                updated_at=now()
            where id=:id
            """)
            .params(Maps.of("id", id, "status", nextStatus, "reason", reason == null ? null : reason.trim()))
            .update();

        writeAudit(actorId, "product.status.change", id, Maps.of("status", beforeStatus), Maps.of("status", nextStatus, "reason", reason), correlationId);
        return adminProductDetail(id);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> addVariant(String productId, VariantUpsertCommand cmd, String actorId, String correlationId) {
        if (!Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from products where id=:id)").param("id", productId).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm.");
        }
        String sku = cmd.sku().trim().toUpperCase(Locale.ROOT);
        if (Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_variants where upper(sku)=:sku)").param("sku", sku).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.CONFLICT, "SKU_EXISTS", "Mã SKU " + sku + " đã tồn tại.");
        }
        if (Boolean.TRUE.equals(jdbc.sql("""
            select exists(select 1 from product_variants where product_id=:pid and lower(color)=lower(:color) and lower(size)=lower(:size))
            """).params(Map.of("pid", productId, "color", cmd.color().trim(), "size", cmd.size().trim())).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.CONFLICT, "VARIANT_DUPLICATE", "Tổ hợp màu và kích thước này đã tồn tại cho sản phẩm.");
        }
        String variantId = UUID.randomUUID().toString();
        String status = cmd.status() == null || cmd.status().isBlank() ? "active" : cmd.status().trim().toLowerCase(Locale.ROOT);
        jdbc.sql("""
            insert into product_variants(id,product_id,sku,barcode,size,color,color_hex,price_cents,compare_at_price_cents,cost_cents,weight_grams,status)
            values(:id,:productId,:sku,:barcode,:size,:color,:colorHex,:price,:compareAt,:cost,:weight,:status)
            """)
            .params(Maps.of(
                "id", variantId, "productId", productId, "sku", sku, "barcode", cmd.barcode(),
                "size", cmd.size().trim(), "color", cmd.color().trim(), "colorHex", cmd.colorHex().trim(),
                "price", cmd.priceCents(), "compareAt", cmd.compareAtPriceCents(),
                "cost", cmd.costCents(), "weight", cmd.weightGrams(), "status", status
            ))
            .update();

        if (cmd.warehouseId() != null && !cmd.warehouseId().isBlank()) {
            String invId = UUID.randomUUID().toString();
            int opening = Math.max(cmd.openingStock(), 0);
            int inserted = jdbc.sql("""
                insert into inventory_items(id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point)
                select :id,id,:variantId,:stock,0,:safety,:reorder from warehouses where id=:wh and status='active'
                """)
                .params(Map.of(
                    "id", invId, "wh", cmd.warehouseId(), "variantId", variantId,
                    "stock", opening, "safety", Math.max(cmd.safetyStock(), 0), "reorder", Math.max(cmd.reorderPoint(), 0)
                )).update();
            if (inserted == 1 && opening > 0) {
                jdbc.sql("""
                    insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key)
                    values(:id,:item,'opening_balance',:stock,:stock,'variant',:variantId,'Tồn đầu khi thêm phiên bản',:key)
                    """)
                    .params(Map.of("id", UUID.randomUUID().toString(), "item", invId, "stock", opening, "variantId", variantId, "key", "variant:" + variantId + ":opening"))
                    .update();
            }
        }
        writeAudit(actorId, "product.variant.create", variantId, null, Maps.of("productId", productId, "sku", sku, "color", cmd.color(), "size", cmd.size(), "priceCents", cmd.priceCents()), correlationId);
        return adminProductDetail(productId);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> updateVariant(String productId, String variantId, VariantUpsertCommand cmd, String actorId, String correlationId) {
        Map<String, Object> existing = jdbc.sql("""
            select id,sku,size,color,price_cents,status from product_variants where id=:vid and product_id=:pid
            """).params(Map.of("vid", variantId, "pid", productId)).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "sku", rs.getString("sku"), "size", rs.getString("size"),
                "color", rs.getString("color"), "priceCents", rs.getLong("price_cents"), "status", rs.getString("status")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "VARIANT_NOT_FOUND", "Không tìm thấy phiên bản."));

        String sku = cmd.sku().trim().toUpperCase(Locale.ROOT);
        if (Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_variants where upper(sku)=:sku and id<>:vid)")
            .params(Map.of("sku", sku, "vid", variantId)).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.CONFLICT, "SKU_EXISTS", "Mã SKU " + sku + " đã được sử dụng.");
        }
        if (Boolean.TRUE.equals(jdbc.sql("""
            select exists(select 1 from product_variants where product_id=:pid and lower(color)=lower(:color) and lower(size)=lower(:size) and id<>:vid)
            """).params(Map.of("pid", productId, "color", cmd.color().trim(), "size", cmd.size().trim(), "vid", variantId)).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.CONFLICT, "VARIANT_DUPLICATE", "Đã tồn tại phiên bản khác cùng màu và kích thước.");
        }
        String nextStatus = cmd.status() == null || cmd.status().isBlank() ? String.valueOf(existing.get("status")) : cmd.status().trim().toLowerCase(Locale.ROOT);
        if (!"active".equals(nextStatus) && "active".equals(existing.get("status"))) {
            String prodStatus = jdbc.sql("select status from products where id=:pid").param("pid", productId).query(String.class).single();
            long otherActive = jdbc.sql("select count(*) from product_variants where product_id=:pid and status='active' and id<>:vid")
                .params(Map.of("pid", productId, "vid", variantId)).query(Long.class).single();
            if ("active".equals(prodStatus) && otherActive == 0) {
                throw new ApiException(HttpStatus.CONFLICT, "LAST_ACTIVE_VARIANT", "Sản phẩm đang bán phải có ít nhất một phiên bản đang hoạt động. Hãy ngừng bán sản phẩm nếu muốn đóng tất cả phiên bản.");
            }
        }
        jdbc.sql("""
            update product_variants
            set sku=:sku,barcode=:barcode,size=:size,color=:color,color_hex=:colorHex,
                price_cents=:price,compare_at_price_cents=:compareAt,cost_cents=:cost,weight_grams=:weight,status=:status,updated_at=now()
            where id=:vid and product_id=:pid
            """)
            .params(Maps.of(
                "vid", variantId, "pid", productId, "sku", sku, "barcode", cmd.barcode(),
                "size", cmd.size().trim(), "color", cmd.color().trim(), "colorHex", cmd.colorHex().trim(),
                "price", cmd.priceCents(), "compareAt", cmd.compareAtPriceCents(),
                "cost", cmd.costCents(), "weight", cmd.weightGrams(), "status", nextStatus
            ))
            .update();
        writeAudit(actorId, "product.variant.update", variantId, existing, Maps.of("sku", sku, "priceCents", cmd.priceCents(), "status", nextStatus), correlationId);
        return adminProductDetail(productId);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> deleteVariant(String productId, String variantId, String actorId, String correlationId) {
        long orderRefs = jdbc.sql("select count(*) from order_items where variant_id=:vid").param("vid", variantId).query(Long.class).single();
        long invRefs = jdbc.sql("select coalesce(sum(on_hand+reserved),0) from inventory_items where variant_id=:vid").param("vid", variantId).query(Long.class).single();
        if (orderRefs > 0 || invRefs > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "VARIANT_IN_USE", "Phiên bản đã có đơn hàng hoặc tồn kho; vui lòng chuyển trạng thái sang 'Ngừng bán' thay vì xóa.");
        }
        String prodStatus = jdbc.sql("select status from products where id=:pid").param("pid", productId).query(String.class).optional()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm."));
        long otherActive = jdbc.sql("select count(*) from product_variants where product_id=:pid and status='active' and id<>:vid")
            .params(Map.of("pid", productId, "vid", variantId)).query(Long.class).single();
        if ("active".equals(prodStatus) && otherActive == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_ACTIVE_VARIANT", "Không thể xóa phiên bản cuối cùng của sản phẩm đang bán.");
        }
        jdbc.sql("delete from cart_items where variant_id=:vid").param("vid", variantId).update();
        jdbc.sql("delete from inventory_items where variant_id=:vid").param("vid", variantId).update();
        int deleted = jdbc.sql("delete from product_variants where id=:vid and product_id=:pid")
            .params(Map.of("vid", variantId, "pid", productId)).update();
        if (deleted != 1) throw new ApiException(HttpStatus.NOT_FOUND, "VARIANT_NOT_FOUND", "Không tìm thấy phiên bản.");
        writeAudit(actorId, "product.variant.delete", variantId, Maps.of("productId", productId), Maps.of("deleted", true), correlationId);
        return adminProductDetail(productId);
    }

    public List<Map<String, Object>> listMedia(String productId) {
        return jdbc.sql("""
            select id,product_id,variant_id,color,storage_key,public_url,media_type,alt_text,sort_order,is_primary
            from product_media where product_id=:pid
            order by is_primary desc, sort_order asc, created_at asc, id asc
            """).param("pid", productId).query((rs, rowNum) -> {
                String url = rs.getString("public_url");
                return Maps.of(
                    "id", rs.getString("id"),
                    "productId", rs.getString("product_id"),
                    "variantId", rs.getString("variant_id"),
                    "color", rs.getString("color"),
                    "storageKey", rs.getString("storage_key"),
                    "publicUrl", url,
                    "mediaType", rs.getString("media_type"),
                    "altText", rs.getString("alt_text"),
                    "sortOrder", rs.getInt("sort_order"),
                    "isPrimary", rs.getBoolean("is_primary"),
                    "isAtlasSprite", "/product-atlas.png".equals(url) || "/catalog-atlas-v2.png".equals(url)
                );
            }).list();
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> addMedia(String productId, String publicUrl, String storageKey, String altText) {
        return addMedia(productId, publicUrl, storageKey, altText, null, null, false);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public Map<String, Object> addMedia(
        String productId,
        String publicUrlRaw,
        String storageKey,
        String altText,
        String variantId,
        String color,
        boolean setPrimary
    ) {
        String normalizedUrl = normalizeAssetUrl(publicUrlRaw);
        String expected = "/api/assets/" + storageKey;
        if (!expected.equals(normalizedUrl)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MEDIA_URL_INVALID", "URL ảnh không khớp với tệp đã tải lên.");
        }
        if (!Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from products where id=:pid)").param("pid", productId).query(Boolean.class).single())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Không tìm thấy sản phẩm.");
        }
        boolean hasPrimary = Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_media where product_id=:pid and is_primary=true)")
            .param("pid", productId).query(Boolean.class).single());
        boolean makePrimary = setPrimary || !hasPrimary;
        if (makePrimary) {
            jdbc.sql("update product_media set is_primary=false,updated_at=now() where product_id=:pid and is_primary=true")
                .param("pid", productId).update();
        }
        String id = UUID.randomUUID().toString();
        jdbc.sql("""
            insert into product_media(id,product_id,variant_id,color,storage_key,public_url,media_type,alt_text,sort_order,is_primary)
            values(:id,:productId,:variantId,:color,:storageKey,:publicUrl,'image',:altText,
              coalesce((select max(sort_order)+1 from product_media where product_id=:productId),0),:isPrimary)
            """)
            .params(Maps.of(
                "id", id, "productId", productId,
                "variantId", variantId == null || variantId.isBlank() ? null : variantId,
                "color", color == null || color.isBlank() ? null : color.trim(),
                "storageKey", storageKey, "publicUrl", expected, "altText", altText.trim(), "isPrimary", makePrimary
            ))
            .update();
        return Maps.of("id", id, "productId", productId, "storageKey", storageKey, "publicUrl", expected, "altText", altText.trim(), "isPrimary", makePrimary, "color", color);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public List<Map<String, Object>> updateMedia(
        String productId,
        String mediaId,
        String altText,
        String color,
        String variantId,
        Boolean isPrimary,
        String replacementStorageKey,
        String replacementPublicUrl
    ) {
        Map<String, Object> existing = jdbc.sql("""
            select id,storage_key,public_url,alt_text,color,variant_id,is_primary from product_media where id=:mid and product_id=:pid
            """).params(Map.of("mid", mediaId, "pid", productId)).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "storageKey", rs.getString("storage_key"),
                "publicUrl", rs.getString("public_url"), "altText", rs.getString("alt_text"),
                "color", rs.getString("color"), "variantId", rs.getString("variant_id"), "isPrimary", rs.getBoolean("is_primary")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEDIA_NOT_FOUND", "Không tìm thấy ảnh sản phẩm."));

        String nextStorageKey = String.valueOf(existing.get("storageKey"));
        String nextPublicUrl = String.valueOf(existing.get("publicUrl"));
        String oldKeyToDelete = null;
        if (replacementStorageKey != null && !replacementStorageKey.isBlank()) {
            String normalized = normalizeAssetUrl(replacementPublicUrl);
            if (!("/api/assets/" + replacementStorageKey).equals(normalized)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MEDIA_URL_INVALID", "URL ảnh thay thế không khớp tệp.");
            }
            oldKeyToDelete = nextStorageKey;
            nextStorageKey = replacementStorageKey;
            nextPublicUrl = "/api/assets/" + replacementStorageKey;
        }
        if (Boolean.TRUE.equals(isPrimary)) {
            jdbc.sql("update product_media set is_primary=false,updated_at=now() where product_id=:pid and is_primary=true and id<>:mid")
                .params(Map.of("pid", productId, "mid", mediaId)).update();
        }
        jdbc.sql("""
            update product_media
            set storage_key=:storageKey,
                public_url=:publicUrl,
                alt_text=:altText,
                color=:color,
                variant_id=:variantId,
                is_primary=coalesce(:isPrimary, is_primary),
                updated_at=now()
            where id=:mid and product_id=:pid
            """)
            .params(Maps.of(
                "mid", mediaId, "pid", productId,
                "storageKey", nextStorageKey, "publicUrl", nextPublicUrl,
                "altText", altText != null && !altText.isBlank() ? altText.trim() : existing.get("altText"),
                "color", color != null ? (color.isBlank() ? null : color.trim()) : existing.get("color"),
                "variantId", variantId != null ? (variantId.isBlank() ? null : variantId) : existing.get("variantId"),
                "isPrimary", isPrimary
            ))
            .update();

        if (oldKeyToDelete != null && !oldKeyToDelete.equals(nextStorageKey)) {
            cleanupUnusedFile(oldKeyToDelete);
        }
        return listMedia(productId);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public List<Map<String, Object>> reorderMedia(String productId, List<String> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) return listMedia(productId);
        for (int i = 0; i < orderedIds.size(); i++) {
            jdbc.sql("update product_media set sort_order=:order,updated_at=now() where id=:mid and product_id=:pid")
                .params(Map.of("order", i, "mid", orderedIds.get(i), "pid", productId)).update();
        }
        return listMedia(productId);
    }

    @Transactional
    @CacheEvict(cacheNames = "catalog", allEntries = true)
    public List<Map<String, Object>> deleteMedia(String productId, String mediaId) {
        Map<String, Object> existing = jdbc.sql("""
            select storage_key,is_primary from product_media where id=:mid and product_id=:pid
            """).params(Map.of("mid", mediaId, "pid", productId)).query((rs, rowNum) -> Maps.of(
                "storageKey", rs.getString("storage_key"), "isPrimary", rs.getBoolean("is_primary")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEDIA_NOT_FOUND", "Không tìm thấy ảnh."));

        String prodStatus = jdbc.sql("select status from products where id=:pid").param("pid", productId).query(String.class).single();
        long mediaCount = jdbc.sql("select count(*) from product_media where product_id=:pid").param("pid", productId).query(Long.class).single();
        if ("active".equals(prodStatus) && mediaCount <= 1) {
            throw new ApiException(HttpStatus.CONFLICT, "LAST_PRODUCT_MEDIA", "Sản phẩm đang bán phải giữ lại ít nhất một ảnh.");
        }

        jdbc.sql("delete from product_media where id=:mid and product_id=:pid")
            .params(Map.of("mid", mediaId, "pid", productId)).update();

        if (Boolean.TRUE.equals(existing.get("isPrimary"))) {
            jdbc.sql("""
                update product_media set is_primary=true,updated_at=now()
                where id=(select id from product_media where product_id=:pid order by sort_order asc, created_at asc limit 1)
                """).param("pid", productId).update();
        }
        cleanupUnusedFile(String.valueOf(existing.get("storageKey")));
        return listMedia(productId);
    }

    private PublishChecklist evaluatePublishChecklist(String productId) {
        Map<String, Object> prod = jdbc.sql("""
            select name,description from products where id=:pid
            """).param("pid", productId).query((rs, rowNum) -> Maps.of(
                "name", rs.getString("name"), "description", rs.getString("description")
            )).single();
        boolean hasName = prod.get("name") != null && String.valueOf(prod.get("name")).trim().length() >= 2;
        boolean hasDescription = prod.get("description") != null && String.valueOf(prod.get("description")).trim().length() >= 20;
        boolean hasCategory = Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_categories where product_id=:pid)").param("pid", productId).query(Boolean.class).single());
        boolean hasVariant = Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_variants where product_id=:pid and status='active' and price_cents>0)").param("pid", productId).query(Boolean.class).single());
        boolean hasMedia = Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from product_media where product_id=:pid)").param("pid", productId).query(Boolean.class).single());

        List<String> missing = new ArrayList<>();
        if (!hasName) missing.add("Tên sản phẩm");
        if (!hasDescription) missing.add("Mô tả tối thiểu 20 ký tự");
        if (!hasCategory) missing.add("Danh mục chính");
        if (!hasVariant) missing.add("Ít nhất 1 phiên bản đang bán có giá hợp lệ");
        if (!hasMedia) missing.add("Ít nhất 1 hình ảnh sản phẩm");
        return new PublishChecklist(hasName, hasDescription, hasCategory, hasVariant, hasMedia, missing.isEmpty(), missing);
    }

    private void cleanupUnusedFile(String storageKey) {
        if (storageKey == null || !storageKey.startsWith("products/")) return;
        long refs = jdbc.sql("select count(*) from product_media where storage_key=:key").param("key", storageKey).query(Long.class).single();
        if (refs == 0 && mediaStorageProvider != null && mediaStorageProvider.getIfAvailable() != null) {
            mediaStorageProvider.getIfAvailable().deleteIfExists(storageKey);
        }
    }

    private String normalizeAssetUrl(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("/api/commerce/assets/")) {
            return "/api/assets/" + trimmed.substring("/api/commerce/assets/".length());
        }
        return trimmed;
    }

    private void writeAudit(String actorId, String action, String entityId, Object before, Object after, String correlationId) {
        String databaseActor = actorId == null ? null : jdbc.sql("select id from users where id=:id")
            .param("id", actorId).query(String.class).optional().orElse(null);
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,'product',:entityId,cast(:before as jsonb),cast(:after as jsonb),:correlation)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actor", databaseActor,
                "action", action,
                "entityId", entityId,
                "before", before == null ? null : toNullableJson(before),
                "after", toNullableJson(after),
                "correlation", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            )).update();
    }

    private ProductRow productRow(ResultSet rs, int rowNum) throws SQLException {
        return new ProductRow(
            rs.getString("id"), rs.getString("slug"), rs.getString("name"), rs.getString("subtitle"),
            rs.getString("description"), rs.getString("material"), rs.getBoolean("featured"), rs.getString("status"),
            rs.getTimestamp("published_at") == null ? null : rs.getTimestamp("published_at").toInstant(),
            rs.getString("care_instructions"), rs.getString("fit_notes"), rs.getString("model_info"),
            rs.getString("measurements_json"), rs.getString("size_guide_json"),
            rs.getTimestamp("discontinued_at") == null ? null : rs.getTimestamp("discontinued_at").toInstant(),
            rs.getString("discontinued_reason"),
            rs.getString("category_id"), rs.getString("category_slug"), rs.getString("category_name")
        );
    }

    private Map<String, Object> productMap(
        ProductRow row,
        List<Map<String, Object>> variants,
        List<Map<String, Object>> media,
        ReviewStats reviews
    ) {
        Visual visual = Visual.forSlug(row.slug());
        Map<String, Object> primary = media.isEmpty() ? null : media.getFirst();
        String primaryUrl = primary == null ? "/product-atlas.png" : String.valueOf(primary.get("url"));
        boolean isAtlasSprite = primary == null || Boolean.TRUE.equals(primary.get("isAtlasSprite"));
        String altText = primary == null ? row.name() : String.valueOf(primary.get("altText"));
        boolean isNew = row.publishedAt() != null && row.publishedAt().isAfter(Instant.now().minus(NEW_PRODUCT_WINDOW));

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", row.id());
        map.put("slug", row.slug());
        map.put("name", row.name());
        map.put("subtitle", value(row.subtitle()));
        map.put("description", row.description());
        map.put("material", value(row.material()));
        map.put("status", row.status());
        map.put("category", row.categoryName());
        map.put("categorySlug", row.categorySlug());
        map.put("categoryId", row.categoryId());
        map.put("featured", row.featured());
        map.put("isNew", isNew);
        map.put("publishedAt", row.publishedAt() == null ? null : row.publishedAt().toString());
        map.put("publishedAtEpoch", row.publishedAt() == null ? 0L : row.publishedAt().toEpochMilli());
        map.put("rating", reviews.averageRating());
        map.put("reviewCount", reviews.reviewCount());
        map.put("isAtlasSprite", isAtlasSprite);
        map.put("atlasPosition", isAtlasSprite ? visual.position() : "center");
        map.put("atlasImage", primaryUrl);
        map.put("atlasSize", isAtlasSprite ? visual.size() : "cover");
        map.put("imageAlt", altText);
        map.put("media", media);
        map.put("careInstructions", value(row.careInstructions()));
        map.put("fitNotes", value(row.fitNotes()));
        map.put("modelInfo", row.modelInfo());
        map.put("measurements", parseJsonObject(row.measurementsJson()));
        map.put("sizeGuide", parseJsonObject(row.sizeGuideJson()));
        map.put("discontinuedAt", row.discontinuedAt() == null ? null : row.discontinuedAt().toString());
        map.put("discontinuedReason", row.discontinuedReason());
        map.put("variants", variants);
        return map;
    }

    private Object parseJsonObject(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return objectMapper.readValue(raw, new TypeReference<Map<String, Object>>() {});
        } catch (JacksonException ignored) {
            return null;
        }
    }

    private String toNullableJson(Object value) {
        if (value == null) return null;
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "JSON_INVALID", "Dữ liệu cấu hình sản phẩm không hợp lệ.");
        }
    }

    private static String normalizeText(String input) {
        if (input == null) return "";
        String decomposed = Normalizer.normalize(input.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        return decomposed.replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ").trim();
    }

    private static long numberVal(Object obj) {
        return obj instanceof Number n ? n.longValue() : 0L;
    }

    private String value(String value) { return value == null ? "" : value; }

    private record ProductRow(
        String id, String slug, String name, String subtitle, String description, String material,
        boolean featured, String status, Instant publishedAt, String careInstructions, String fitNotes,
        String modelInfo, String measurementsJson, String sizeGuideJson, Instant discontinuedAt,
        String discontinuedReason, String categoryId, String categorySlug, String categoryName
    ) {}
    private record ReviewStats(Double averageRating, int reviewCount) {}
    public record VariantRow(String id,String productId,String sku,String size,String color,String colorHex,long priceCents,String productName,String slug,String imageUrl,int available) {}
    private record PublishChecklist(
        boolean hasName, boolean hasDescription, boolean hasCategory, boolean hasActivePricedVariant,
        boolean hasMedia, boolean readyToPublish, List<String> missingItems
    ) {
        Map<String, Object> toMap() {
            return Maps.of(
                "hasName", hasName,
                "hasDescription", hasDescription,
                "hasCategory", hasCategory,
                "hasActivePricedVariant", hasActivePricedVariant,
                "hasMedia", hasMedia,
                "readyToPublish", readyToPublish,
                "missingItems", missingItems
            );
        }
    }
    private record Visual(String position,String size) {
        static Visual forSlug(String slug) {
            String[] expandedSlugs = {
                "ao-khoac-overshirt-am", "polo-det-kim-khoi", "so-mi-lua-vang", "trench-coat-sa",
                "chan-vay-xep-ly-reu", "jeans-ong-con-lam", "cardigan-det-moc", "dam-satin-hoang-hon",
                "bomber-toi-gian", "so-mi-oxford-thanh", "blazer-linen-hien", "quan-cargo-moc",
                "tui-tote-da-doanh", "loafer-da-tram", "khan-lua-tho", "mu-luoi-trai-rung"
            };
            String[] expandedPositions = {
                "0% 0%", "33.333% 0%", "66.667% 0%", "100% 0%",
                "0% 33.333%", "33.333% 33.333%", "66.667% 33.333%", "100% 33.333%",
                "0% 66.667%", "33.333% 66.667%", "66.667% 66.667%", "100% 66.667%",
                "0% 100%", "33.333% 100%", "66.667% 100%", "100% 100%"
            };
            for (int i = 0; i < expandedSlugs.length; i++) {
                if (expandedSlugs[i].equals(slug)) {
                    return new Visual(expandedPositions[i], "400% 400%");
                }
            }
            int index = switch (slug) {
                case "dam-midi-om-nhe-an" -> 1; case "quan-ong-rong-thanh" -> 2; case "so-mi-resort-tram" -> 3;
                case "quan-chinos-vung" -> 4; case "tui-deo-cheo-net" -> 5; default -> 0;
            };
            String[] positions = {"0% 0%","50% 0%","100% 0%","0% 100%","50% 100%","100% 100%"};
            return new Visual(positions[index], "300% 200%");
        }
    }

    public record CreateProduct(String id,String slug,String name,String subtitle,String description,String material,String status,boolean featured,
        String categoryId,String variantId,String sku,String size,String color,String colorHex,long priceCents,Long compareAtPriceCents,Long costCents,
        String warehouseId,int openingStock,int safetyStock,int reorderPoint) {}
    public record AdminCreateProduct(String name,String slug,String subtitle,String description,String material,String status,boolean featured,
        String categoryId,InitialVariant initialVariant,String careInstructions,String fitNotes,String modelInfo,Map<String,Object> measurements,Map<String,Object> sizeGuide) {
        public AdminCreateProduct(String name,String slug,String subtitle,String description,String material,String status,boolean featured,
            String categoryId,InitialVariant initialVariant) {
            this(name, slug, subtitle, description, material, status, featured, categoryId, initialVariant, null, null, null, null, null);
        }
    }
    public record AdminUpdateProduct(String name,String slug,String subtitle,String description,String material,boolean featured,
        String categoryId,String careInstructions,String fitNotes,String modelInfo,Map<String,Object> measurements,Map<String,Object> sizeGuide) {}
    public record InitialVariant(String sku,String size,String color,String colorHex,long priceCents,Long compareAtPriceCents,
        String warehouseId,int openingStock,int safetyStock,int reorderPoint,String barcode,Long costCents,Integer weightGrams) {
        public InitialVariant(String sku,String size,String color,String colorHex,long priceCents,Long compareAtPriceCents,
            String warehouseId,int openingStock,int safetyStock,int reorderPoint) {
            this(sku, size, color, colorHex, priceCents, compareAtPriceCents, warehouseId, openingStock, safetyStock, reorderPoint, null, null, null);
        }
    }
    public record VariantUpsertCommand(String sku,String barcode,String size,String color,String colorHex,long priceCents,Long compareAtPriceCents,
        Long costCents,Integer weightGrams,String status,String warehouseId,int openingStock,int safetyStock,int reorderPoint) {}
}
