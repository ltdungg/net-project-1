package vn.netfashion.commerce.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiEnvelope;

@RestController
@RequestMapping("/api/admin/inventory")
@PreAuthorize("hasAnyRole('STAFF','MANAGER','ADMIN')")
public class InventoryController {
    private final InventoryService inventory;

    public InventoryController(InventoryService inventory) {
        this.inventory = inventory;
    }

    @GetMapping
    ApiEnvelope<Map<String, Object>> dashboard() {
        return ApiEnvelope.ok(inventory.dashboard());
    }

    @GetMapping("/operations")
    ApiEnvelope<Map<String, Object>> operations(@RequestParam(required = false) String type, @RequestParam(required = false) String status) {
        return ApiEnvelope.ok(inventory.listOperations(type, status));
    }

    @GetMapping("/operations/{id}")
    ApiEnvelope<Map<String, Object>> operationDetail(@PathVariable String id) {
        return ApiEnvelope.ok(inventory.operationDetail(id));
    }

    @GetMapping("/shortages")
    ApiEnvelope<Map<String, Object>> shortages(@RequestParam(required = false) String status) {
        return ApiEnvelope.ok(inventory.listShortages(status));
    }

    @PostMapping("/shortages/{id}/resolve")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_INVENTORY_WRITE')")
    ApiEnvelope<Map<String, Object>> resolveShortage(
        @PathVariable String id,
        @Valid @RequestBody ResolveShortageRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(inventory.resolveShortage(
            id,
            new InventoryService.ResolveShortageCommand(request.orderId(), request.action(), request.targetWarehouseId(), request.note()),
            actor,
            correlationId
        ));
    }

    @PostMapping("/receipts")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_INVENTORY_WRITE')")
    ApiEnvelope<Map<String, Object>> receipt(
        @Valid @RequestBody ReceiptRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(inventory.receipt(request.command(), actor, correlationId));
    }

    @PostMapping("/transfers")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_INVENTORY_WRITE')")
    ApiEnvelope<Map<String, Object>> transfer(
        @Valid @RequestBody TransferRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(inventory.transfer(request.command(), actor, correlationId));
    }

    @PostMapping("/transfers/{id}/receive")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_INVENTORY_WRITE')")
    ApiEnvelope<Map<String, Object>> receiveTransfer(
        @PathVariable String id,
        @Valid @RequestBody ReceiveTransferRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        List<InventoryService.ReceiveTransferLine> lines = request.items() == null
            ? List.of()
            : request.items().stream().map(i -> new InventoryService.ReceiveTransferLine(
                i.operationItemId(), i.variantId(), i.receivedQuantity(), i.damagedQuantity(), i.lostQuantity(), i.discrepancyReason()
            )).toList();
        return ApiEnvelope.ok(inventory.receiveTransfer(
            id,
            new InventoryService.ReceiveTransferCommand(lines, request.notes()),
            actor,
            correlationId
        ));
    }

    @PostMapping("/counts")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN') or hasAuthority('PERM_INVENTORY_WRITE')")
    ApiEnvelope<Map<String, Object>> stocktake(
        @Valid @RequestBody CountRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(inventory.stocktake(request.command(), actor, correlationId));
    }

    @PostMapping("/adjust")
    @PreAuthorize("hasAnyRole('MANAGER','ADMIN')")
    ApiEnvelope<Map<String, Object>> adjust(
        @Valid @RequestBody AdjustmentRequest request,
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(inventory.adjust(request.command(), actor, correlationId));
    }

    @PostMapping("/reservations/release-expired")
    ApiEnvelope<Map<String, Object>> releaseExpired(
        @AuthenticationPrincipal AuthPrincipal actor,
        @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId
    ) {
        return ApiEnvelope.ok(inventory.releaseExpired(actor, correlationId));
    }

    @GetMapping(value = "/export", produces = "text/csv;charset=UTF-8")
    ResponseEntity<byte[]> export() {
        byte[] csv = ("\uFEFF" + inventory.csv()).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=net-inventory.csv")
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(csv);
    }

    public record ReceiptItemInput(
        String inventoryItemId,
        String variantId,
        @Min(1) int quantity,
        Long unitCostCents,
        String note
    ) {}

    public record ReceiptRequest(
        @NotBlank String warehouseId,
        String inventoryItemId,
        Integer quantity,
        Long unitCostCents,
        @Valid List<ReceiptItemInput> items,
        @Size(max = 120) String referenceNumber,
        @NotBlank @Size(max = 160) String idempotencyKey,
        @NotBlank @Size(min = 3, max = 500) String reason,
        @Size(max = 2000) String notes
    ) {
        InventoryService.Receipt command() {
            List<InventoryService.ReceiptLine> lines = items != null && !items.isEmpty()
                ? items.stream().map(i -> new InventoryService.ReceiptLine(i.inventoryItemId(), i.variantId(), i.quantity(), i.unitCostCents(), i.note())).toList()
                : List.of(new InventoryService.ReceiptLine(inventoryItemId, null, quantity == null ? 0 : quantity, unitCostCents, notes));
            return new InventoryService.Receipt(warehouseId, inventoryItemId, quantity == null ? 0 : quantity, unitCostCents, lines, referenceNumber, idempotencyKey, reason, notes);
        }
    }

    public record TransferItemInput(
        String sourceInventoryItemId,
        String variantId,
        @Min(1) int quantity,
        String note
    ) {}

    public record TransferRequest(
        String sourceWarehouseId,
        String sourceInventoryItemId,
        @NotBlank String destinationWarehouseId,
        Integer quantity,
        @Valid List<TransferItemInput> items,
        @Size(max = 120) String referenceNumber,
        @NotBlank @Size(max = 160) String idempotencyKey,
        @NotBlank @Size(min = 3, max = 500) String reason,
        @Size(max = 2000) String notes
    ) {
        InventoryService.Transfer command() {
            List<InventoryService.TransferLine> lines = items != null && !items.isEmpty()
                ? items.stream().map(i -> new InventoryService.TransferLine(i.sourceInventoryItemId(), i.variantId(), i.quantity(), i.note())).toList()
                : List.of(new InventoryService.TransferLine(sourceInventoryItemId, null, quantity == null ? 0 : quantity, notes));
            return new InventoryService.Transfer(sourceWarehouseId, sourceInventoryItemId, destinationWarehouseId, quantity == null ? 0 : quantity, lines, referenceNumber, idempotencyKey, reason, notes);
        }
    }

    public record ReceiveTransferItemInput(
        String operationItemId,
        String variantId,
        @Min(0) int receivedQuantity,
        @Min(0) int damagedQuantity,
        @Min(0) int lostQuantity,
        @Size(max = 500) String discrepancyReason
    ) {}

    public record ReceiveTransferRequest(
        @Valid @NotNull List<ReceiveTransferItemInput> items,
        @Size(max = 2000) String notes
    ) {}

    public record CountRequest(
        @NotBlank String inventoryItemId,
        @Min(0) int actualQuantity,
        @Size(max = 120) String referenceNumber,
        @NotBlank @Size(max = 160) String idempotencyKey,
        @NotBlank @Size(min = 3, max = 500) String reason,
        @Size(max = 2000) String notes
    ) {
        InventoryService.Stocktake command() {
            return new InventoryService.Stocktake(inventoryItemId, actualQuantity, referenceNumber, idempotencyKey, reason, notes);
        }
    }

    public record AdjustmentRequest(
        @NotBlank String inventoryItemId,
        @NotNull Integer quantityDelta,
        @Size(max = 120) String referenceNumber,
        @NotBlank @Size(max = 160) String idempotencyKey,
        @NotBlank @Size(min = 3, max = 500) String reason,
        @Size(max = 2000) String notes
    ) {
        InventoryService.Adjustment command() {
            return new InventoryService.Adjustment(inventoryItemId, quantityDelta, referenceNumber, idempotencyKey, reason, notes);
        }
    }

    public record ResolveShortageRequest(
        String orderId,
        @NotBlank String action,
        String targetWarehouseId,
        @Size(max = 1000) String note
    ) {}
}
