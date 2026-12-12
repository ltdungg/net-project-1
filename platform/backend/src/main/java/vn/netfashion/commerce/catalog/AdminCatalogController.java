package vn.netfashion.commerce.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;
import vn.netfashion.commerce.common.CorrelationIdFilter;

@RestController
@RequestMapping("/api/admin/products")
public class AdminCatalogController {
    private final CatalogService catalog;
    private final AccountService accounts;

    public AdminCatalogController(CatalogService catalog, AccountService accounts) {
        this.catalog = catalog;
        this.accounts = accounts;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN') or hasAuthority('PERM_catalog.view') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> products(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String category,
        @RequestParam(defaultValue = "25") int limit,
        @RequestParam(defaultValue = "0") int offset
    ) {
        return ApiEnvelope.ok(catalog.adminProductsPaged(search, status, category, limit, offset));
    }

    @GetMapping("/export")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN') or hasAuthority('PERM_catalog.view') or hasAuthority('PERM_catalog.manage')")
    ResponseEntity<byte[]> exportCsv(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String category
    ) {
        byte[] csv = catalog.exportAdminProductsCsv(search, status, category);
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"net-products.csv\"")
            .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
            .body(csv);
    }

    @GetMapping("/options")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> options() {
        return ApiEnvelope.ok(catalog.adminOptions());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN') or hasAuthority('PERM_catalog.view') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> detail(@PathVariable String id) {
        return ApiEnvelope.ok(catalog.adminProductDetail(id));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ResponseEntity<ApiEnvelope<Map<String, Object>>> create(
        @Valid @RequestBody ProductRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        accounts.ensure(actor);
        CatalogService.InitialVariant variant = request.initialVariant() == null ? null : request.initialVariant().command();
        var result = catalog.createAdminProduct(new CatalogService.AdminCreateProduct(
            request.name(), request.slug(), request.subtitle(), request.description(), request.material(), request.status(),
            request.featured(), request.categoryId(), variant, request.careInstructions(), request.fitNotes(),
            request.modelInfo(), request.measurements(), request.sizeGuide()
        ), actor == null ? null : actor.id(), correlationId);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.ok(result));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> update(
        @PathVariable String id,
        @Valid @RequestBody UpdateProductRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        accounts.ensure(actor);
        return ApiEnvelope.ok(catalog.updateAdminProduct(
            id,
            new CatalogService.AdminUpdateProduct(
                request.name(), request.slug(), request.subtitle(), request.description(), request.material(),
                request.featured(), request.categoryId(), request.careInstructions(), request.fitNotes(),
                request.modelInfo(), request.measurements(), request.sizeGuide()
            ),
            actor == null ? null : actor.id(),
            correlationId
        ));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> changeStatus(
        @PathVariable String id,
        @Valid @RequestBody ProductStatusRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        accounts.ensure(actor);
        return ApiEnvelope.ok(catalog.changeAdminProductStatus(id, request.status(), request.reason(), actor == null ? null : actor.id(), correlationId));
    }

    @PostMapping("/{id}/variants")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ResponseEntity<ApiEnvelope<Map<String, Object>>> addVariant(
        @PathVariable String id,
        @Valid @RequestBody VariantRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        accounts.ensure(actor);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.ok(
            catalog.addVariant(id, request.command(), actor == null ? null : actor.id(), correlationId)
        ));
    }

    @PatchMapping("/{id}/variants/{variantId}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> updateVariant(
        @PathVariable String id,
        @PathVariable String variantId,
        @Valid @RequestBody VariantRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        accounts.ensure(actor);
        return ApiEnvelope.ok(catalog.updateVariant(id, variantId, request.command(), actor == null ? null : actor.id(), correlationId));
    }

    @DeleteMapping("/{id}/variants/{variantId}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<Map<String, Object>> deleteVariant(
        @PathVariable String id,
        @PathVariable String variantId,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestAttribute(name = CorrelationIdFilter.ATTRIBUTE, required = false) String correlationId
    ) {
        accounts.ensure(actor);
        return ApiEnvelope.ok(catalog.deleteVariant(id, variantId, actor == null ? null : actor.id(), correlationId));
    }

    @GetMapping("/{id}/media")
    @PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN') or hasAuthority('PERM_catalog.view') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<List<Map<String, Object>>> listMedia(@PathVariable String id) {
        return ApiEnvelope.ok(catalog.listMedia(id));
    }

    @PostMapping("/{id}/media")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ResponseEntity<ApiEnvelope<Map<String, Object>>> media(@PathVariable String id, @Valid @RequestBody MediaRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.ok(
            catalog.addMedia(id, request.publicUrl(), request.storageKey(), request.altText(),
                request.variantId(), request.color(), Boolean.TRUE.equals(request.isPrimary()))
        ));
    }

    @PatchMapping("/{id}/media/{mediaId}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<List<Map<String, Object>>> updateMedia(
        @PathVariable String id,
        @PathVariable String mediaId,
        @Valid @RequestBody UpdateMediaRequest request
    ) {
        return ApiEnvelope.ok(catalog.updateMedia(
            id, mediaId, request.altText(), request.color(), request.variantId(),
            request.isPrimary(), request.replacementStorageKey(), request.replacementPublicUrl()
        ));
    }

    @PutMapping("/{id}/media/reorder")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<List<Map<String, Object>>> reorderMedia(
        @PathVariable String id,
        @Valid @RequestBody ReorderMediaRequest request
    ) {
        return ApiEnvelope.ok(catalog.reorderMedia(id, request.mediaIds()));
    }

    @DeleteMapping("/{id}/media/{mediaId}")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_catalog.manage')")
    ApiEnvelope<List<Map<String, Object>>> deleteMedia(@PathVariable String id, @PathVariable String mediaId) {
        return ApiEnvelope.ok(catalog.deleteMedia(id, mediaId));
    }

    public record ProductRequest(
        @NotBlank @Size(min = 2, max = 160) String name,
        @NotBlank @Pattern(regexp = "^[a-z0-9-]+$") @Size(max = 180) String slug,
        @Size(max = 180) String subtitle,
        @NotBlank @Size(min = 20, max = 5000) String description,
        @Size(max = 300) String material,
        @NotBlank @Pattern(regexp = "^(draft|active|discontinued|archived)$") String status,
        boolean featured,
        @Size(max = 64) String categoryId,
        @Valid InitialVariantRequest initialVariant,
        @Size(max = 2000) String careInstructions,
        @Size(max = 1000) String fitNotes,
        @Size(max = 255) String modelInfo,
        Map<String, Object> measurements,
        Map<String, Object> sizeGuide
    ) {}

    public record UpdateProductRequest(
        @NotBlank @Size(min = 2, max = 160) String name,
        @NotBlank @Pattern(regexp = "^[a-z0-9-]+$") @Size(max = 180) String slug,
        @Size(max = 180) String subtitle,
        @NotBlank @Size(min = 20, max = 5000) String description,
        @Size(max = 300) String material,
        boolean featured,
        @Size(max = 64) String categoryId,
        @Size(max = 2000) String careInstructions,
        @Size(max = 1000) String fitNotes,
        @Size(max = 255) String modelInfo,
        Map<String, Object> measurements,
        Map<String, Object> sizeGuide
    ) {}

    public record ProductStatusRequest(
        @NotBlank @Pattern(regexp = "^(draft|active|discontinued|archived)$") String status,
        @Size(max = 500) String reason
    ) {}

    public record InitialVariantRequest(
        @NotBlank @Size(min = 3, max = 80) String sku,
        @NotBlank @Size(max = 40) String size,
        @NotBlank @Size(max = 80) String color,
        @NotBlank @Pattern(regexp = "^#[0-9a-fA-F]{6}$") String colorHex,
        @Min(1000) @Max(1_000_000_000L) long priceCents,
        @Min(1000) @Max(1_000_000_000L) Long compareAtPriceCents,
        @NotBlank @Size(max = 64) String warehouseId,
        @Min(0) @Max(1_000_000) int openingStock,
        @Min(0) @Max(100_000) int safetyStock,
        @Min(0) @Max(100_000) int reorderPoint,
        @Size(max = 100) String barcode,
        @Min(0) @Max(1_000_000_000L) Long costCents,
        @Min(0) @Max(50_000) Integer weightGrams
    ) {
        @AssertTrue(message = "Giá so sánh phải lớn hơn hoặc bằng giá bán.")
        public boolean isCompareAtPriceValid() {
            return compareAtPriceCents == null || compareAtPriceCents >= priceCents;
        }

        CatalogService.InitialVariant command() {
            return new CatalogService.InitialVariant(sku, size, color, colorHex, priceCents, compareAtPriceCents,
                warehouseId, openingStock, safetyStock, reorderPoint, barcode, costCents, weightGrams);
        }
    }

    public record VariantRequest(
        @NotBlank @Size(min = 3, max = 80) String sku,
        @Size(max = 100) String barcode,
        @NotBlank @Size(max = 40) String size,
        @NotBlank @Size(max = 80) String color,
        @NotBlank @Pattern(regexp = "^#[0-9a-fA-F]{6}$") String colorHex,
        @Min(1000) @Max(1_000_000_000L) long priceCents,
        @Min(1000) @Max(1_000_000_000L) Long compareAtPriceCents,
        @Min(0) @Max(1_000_000_000L) Long costCents,
        @Min(0) @Max(50_000) Integer weightGrams,
        @Pattern(regexp = "^(|active|inactive|discontinued|archived)$") String status,
        @Size(max = 64) String warehouseId,
        @Min(0) @Max(1_000_000) int openingStock,
        @Min(0) @Max(100_000) int safetyStock,
        @Min(0) @Max(100_000) int reorderPoint
    ) {
        @AssertTrue(message = "Giá so sánh phải lớn hơn hoặc bằng giá bán.")
        public boolean isCompareAtPriceValid() {
            return compareAtPriceCents == null || compareAtPriceCents >= priceCents;
        }

        CatalogService.VariantUpsertCommand command() {
            return new CatalogService.VariantUpsertCommand(sku, barcode, size, color, colorHex, priceCents, compareAtPriceCents,
                costCents, weightGrams, status, warehouseId, openingStock, safetyStock, reorderPoint);
        }
    }

    public record MediaRequest(
        @NotBlank @Size(min = 3, max = 500) String storageKey,
        @NotBlank @Size(max = 1000) String publicUrl,
        @NotBlank @Size(min = 2, max = 200) String altText,
        @Size(max = 64) String variantId,
        @Size(max = 100) String color,
        Boolean isPrimary
    ) {}

    public record UpdateMediaRequest(
        @Size(min = 2, max = 200) String altText,
        @Size(max = 100) String color,
        @Size(max = 64) String variantId,
        Boolean isPrimary,
        @Size(max = 500) String replacementStorageKey,
        @Size(max = 1000) String replacementPublicUrl
    ) {}

    public record ReorderMediaRequest(@NotEmpty List<@NotBlank String> mediaIds) {}
}
