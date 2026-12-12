package vn.netfashion.commerce.inventory;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.CsvExportHelper;
import vn.netfashion.commerce.common.IdempotencyKeys;
import vn.netfashion.commerce.common.Maps;
import vn.netfashion.commerce.promotion.PromotionService;

@Service
public class InventoryService {
    private static final Set<String> VALID_SHORTAGE_ACTIONS = Set.of(
        "reallocate_warehouse",
        "notify_customer_delay",
        "cancel_and_notify",
        "close_resolved"
    );

    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<PromotionService> promotionProvider;
    private final ObjectProvider<CacheManager> cacheManagerProvider;

    public InventoryService(JdbcClient jdbc, AccountService accounts, ObjectMapper objectMapper) {
        this(jdbc, accounts, objectMapper, null, null);
    }

    @Autowired
    public InventoryService(
        JdbcClient jdbc,
        AccountService accounts,
        ObjectMapper objectMapper,
        ObjectProvider<PromotionService> promotionProvider,
        ObjectProvider<CacheManager> cacheManagerProvider
    ) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.objectMapper = objectMapper;
        this.promotionProvider = promotionProvider;
        this.cacheManagerProvider = cacheManagerProvider;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard() {
        Map<String, Object> summary = jdbc.sql("""
            select coalesce(sum(on_hand),0) total_on_hand,coalesce(sum(reserved),0) total_reserved,
              coalesce(sum(in_transit),0) total_in_transit,
              coalesce(sum(on_hand-reserved),0) total_available,
              coalesce(sum(greatest(on_hand-reserved-safety_stock,0)),0) total_atp,
              count(*) filter(where on_hand-reserved<=reorder_point) low_stock,
              count(*) filter(where on_hand-reserved<=0) out_of_stock,count(*) sku_count
            from inventory_items
            """).query((rs, rowNum) -> Maps.of(
                "totalOnHand", rs.getLong("total_on_hand"),
                "totalReserved", rs.getLong("total_reserved"),
                "totalInTransit", rs.getLong("total_in_transit"),
                "totalAvailable", rs.getLong("total_available"),
                "totalAtp", rs.getLong("total_atp"),
                "lowStock", rs.getLong("low_stock"),
                "outOfStock", rs.getLong("out_of_stock"),
                "skuCount", rs.getLong("sku_count")
            )).single();
        long openShortagesCount = jdbc.sql("select count(*) from inventory_shortages where status='open'")
            .query(Long.class).single();
        long inTransitTransfersCount = jdbc.sql("select count(*) from inventory_operations where type='transfer' and status='in_transit'")
            .query(Long.class).single();
        List<Map<String, Object>> warehouses = jdbc.sql("select id,code,name,address from warehouses where status='active' order by code")
            .query((rs, rowNum) -> Maps.of("id", rs.getString("id"), "code", rs.getString("code"), "name", rs.getString("name"), "address", rs.getString("address"))).list();
        summary.put("warehouseCount", warehouses.size());
        summary.put("openShortagesCount", openShortagesCount);
        summary.put("inTransitTransfersCount", inTransitTransfersCount);

        List<Map<String, Object>> items = jdbc.sql("""
            select ii.id,ii.warehouse_id,w.code warehouse_code,w.name warehouse_name,ii.variant_id,pv.sku,
              p.name product,pv.size,pv.color,ii.on_hand,ii.reserved,ii.in_transit,ii.safety_stock,ii.reorder_point,
              ii.on_hand-ii.reserved available,greatest(ii.on_hand-ii.reserved-ii.safety_stock,0) atp,
              ii.version,extract(epoch from ii.updated_at)*1000 updated_ms
            from inventory_items ii join warehouses w on w.id=ii.warehouse_id
            join product_variants pv on pv.id=ii.variant_id join products p on p.id=pv.product_id
            where w.status='active' and pv.status<>'archived'
            order by case when ii.on_hand<ii.reserved then -1 when ii.on_hand-ii.reserved<=ii.reorder_point then 0 else 1 end,p.name,pv.sku,w.code
            """).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "warehouseId", rs.getString("warehouse_id"), "warehouseCode", rs.getString("warehouse_code"),
                "warehouseName", rs.getString("warehouse_name"), "variantId", rs.getString("variant_id"), "sku", rs.getString("sku"),
                "product", rs.getString("product"), "size", rs.getString("size"), "color", rs.getString("color"),
                "onHand", rs.getInt("on_hand"), "reserved", rs.getInt("reserved"), "inTransit", rs.getInt("in_transit"),
                "safetyStock", rs.getInt("safety_stock"), "reorderPoint", rs.getInt("reorder_point"),
                "available", rs.getInt("available"), "atp", rs.getInt("atp"),
                "version", rs.getInt("version"), "updatedAt", rs.getBigDecimal("updated_ms").longValue()
            )).list();

        List<Map<String, Object>> variants = jdbc.sql("""
            select pv.id,pv.sku,p.name product,pv.color,pv.size
            from product_variants pv join products p on p.id=pv.product_id
            where pv.status<>'archived' and p.status<>'archived'
            order by p.name,pv.sku
            """).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "sku", rs.getString("sku"),
                "product", rs.getString("product"),
                "color", rs.getString("color"),
                "size", rs.getString("size")
            )).list();

        List<Map<String, Object>> operations = queryOperations(null, null, 25);
        List<Map<String, Object>> movements = jdbc.sql("""
            select im.id,pv.sku,p.name product,w.code warehouse_code,im.type,im.quantity_delta,im.balance_after,
              im.reason,im.reference_id,extract(epoch from im.created_at)*1000 created_ms
            from inventory_movements im join inventory_items ii on ii.id=im.inventory_item_id
            join warehouses w on w.id=ii.warehouse_id join product_variants pv on pv.id=ii.variant_id
            join products p on p.id=pv.product_id order by im.created_at desc limit 30
            """).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "sku", rs.getString("sku"), "product", rs.getString("product"),
                "warehouseCode", rs.getString("warehouse_code"), "type", rs.getString("type"),
                "quantityDelta", rs.getInt("quantity_delta"), "balanceAfter", rs.getInt("balance_after"),
                "reason", rs.getString("reason"), "referenceId", rs.getString("reference_id"), "createdAt", number(rs, "created_ms")
            )).list();
        return Maps.of(
            "summary", summary,
            "warehouses", warehouses,
            "items", items,
            "variants", variants,
            "operations", operations,
            "movements", movements
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listOperations(String type, String status) {
        String normType = type == null || type.isBlank() ? null : type.trim().toLowerCase(Locale.ROOT);
        String normStatus = status == null || status.isBlank() ? null : status.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> items = queryOperations(normType, normStatus, 100);
        return Maps.of("items", items, "total", items.size());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> operationDetail(String operationId) {
        Map<String, Object> op = jdbc.sql("""
            select io.id,io.operation_number,io.type,io.status,io.source_warehouse_id,sw.code source_code,sw.name source_name,
              io.destination_warehouse_id,dw.code dest_code,dw.name dest_name,io.reference_number,io.reason,io.notes,
              u_c.full_name created_by_name,u_r.full_name received_by_name,
              extract(epoch from io.dispatched_at)*1000 dispatched_ms,
              extract(epoch from io.received_at)*1000 received_ms,
              extract(epoch from io.posted_at)*1000 posted_ms,
              extract(epoch from io.created_at)*1000 created_ms
            from inventory_operations io
            left join warehouses sw on sw.id=io.source_warehouse_id
            left join warehouses dw on dw.id=io.destination_warehouse_id
            left join users u_c on u_c.id=io.created_by
            left join users u_r on u_r.id=io.received_by
            where io.id=:id
            """).param("id", operationId).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "operationNumber", rs.getString("operation_number"),
                "type", rs.getString("type"),
                "status", rs.getString("status"),
                "sourceWarehouseId", rs.getString("source_warehouse_id"),
                "sourceWarehouseCode", rs.getString("source_code"),
                "sourceWarehouseName", rs.getString("source_name"),
                "destinationWarehouseId", rs.getString("destination_warehouse_id"),
                "destinationWarehouseCode", rs.getString("dest_code"),
                "destinationWarehouseName", rs.getString("dest_name"),
                "referenceNumber", rs.getString("reference_number"),
                "reason", rs.getString("reason"),
                "notes", rs.getString("notes"),
                "createdByName", rs.getString("created_by_name"),
                "receivedByName", rs.getString("received_by_name"),
                "dispatchedAt", number(rs, "dispatched_ms"),
                "receivedAt", number(rs, "received_ms"),
                "postedAt", number(rs, "posted_ms"),
                "createdAt", number(rs, "created_ms")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OPERATION_NOT_FOUND", "Không tìm thấy chứng từ kho."));

        List<Map<String, Object>> lines = jdbc.sql("""
            select ioi.id,ioi.variant_id,pv.sku,p.name product_name,pv.color,pv.size,
              ioi.source_inventory_item_id,ioi.destination_inventory_item_id,
              ioi.quantity,ioi.expected_quantity,ioi.actual_quantity,ioi.variance,
              ioi.received_quantity,ioi.damaged_quantity,ioi.lost_quantity,ioi.discrepancy_reason,
              ioi.unit_cost_cents,ioi.note
            from inventory_operation_items ioi
            join product_variants pv on pv.id=ioi.variant_id
            join products p on p.id=pv.product_id
            where ioi.operation_id=:id
            order by p.name,pv.sku
            """).param("id", operationId).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "variantId", rs.getString("variant_id"),
                "sku", rs.getString("sku"),
                "productName", rs.getString("product_name"),
                "color", rs.getString("color"),
                "size", rs.getString("size"),
                "sourceInventoryItemId", rs.getString("source_inventory_item_id"),
                "destinationInventoryItemId", rs.getString("destination_inventory_item_id"),
                "quantity", rs.getInt("quantity"),
                "expectedQuantity", (Integer) rs.getObject("expected_quantity"),
                "actualQuantity", (Integer) rs.getObject("actual_quantity"),
                "variance", (Integer) rs.getObject("variance"),
                "receivedQuantity", (Integer) rs.getObject("received_quantity"),
                "damagedQuantity", rs.getInt("damaged_quantity"),
                "lostQuantity", rs.getInt("lost_quantity"),
                "discrepancyReason", rs.getString("discrepancy_reason"),
                "unitCostCents", (Long) rs.getObject("unit_cost_cents"),
                "note", rs.getString("note")
            )).list();

        op.put("items", lines);
        return op;
    }

    @Transactional
    public Map<String, Object> receipt(Receipt command, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        String operationKey = operationKey("receipt", actor, command.idempotencyKey());
        advisoryLock(operationKey);
        Map<String, Object> duplicate = duplicate(operationKey);
        if (duplicate != null) return duplicate;

        boolean whExists = Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from warehouses where id=:id and status='active')")
            .param("id", command.warehouseId()).query(Boolean.class).single());
        if (!whExists) throw new ApiException(HttpStatus.NOT_FOUND, "WAREHOUSE_NOT_FOUND", "Không tìm thấy kho nhận đang hoạt động.");

        List<ReceiptLine> lines = command.effectiveLines();
        if (lines.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EMPTY_LINES", "Phiếu nhập cần ít nhất một mặt hàng.");
        }

        List<ResolvedReceiptLine> resolved = new ArrayList<>();
        for (ReceiptLine line : lines) {
            if (line.quantity() <= 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_QTY", "Số lượng nhập phải lớn hơn 0.");
            }
            String variantId = line.variantId();
            if ((variantId == null || variantId.isBlank()) && line.inventoryItemId() != null && !line.inventoryItemId().isBlank()) {
                Item ref = find(line.inventoryItemId());
                if (!ref.warehouseId().equals(command.warehouseId())) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WAREHOUSE_MISMATCH", "Kho nhận không khớp với dòng tồn.");
                }
                variantId = ref.variantId();
            }
            if (variantId == null || variantId.isBlank()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VARIANT_REQUIRED", "Cần chỉ định biến thể sản phẩm để nhập kho.");
            }
            ensureInventoryItem(command.warehouseId(), variantId, 2, 5);
            String itemId = jdbc.sql("select id from inventory_items where warehouse_id=:w and variant_id=:v")
                .params(Map.of("w", command.warehouseId(), "v", variantId)).query(String.class).single();
            resolved.add(new ResolvedReceiptLine(itemId, variantId, line.quantity(), line.unitCostCents(), line.note()));
        }

        resolved.sort(java.util.Comparator.comparing(ResolvedReceiptLine::inventoryItemId));
        String operationId = UUID.randomUUID().toString();
        String number = createOperation(operationId, "receipt", "posted", null, command.warehouseId(), command.referenceNumber(), operationKey, command.reason(), command.notes(), actor.id(), null);

        int totalQty = 0;
        for (ResolvedReceiptLine line : resolved) {
            Item item = lock(line.inventoryItemId());
            int balance = item.onHand() + line.quantity();
            updateBalance(item.id(), balance, item.reserved());
            operationItem(operationId, item.variantId(), null, item.id(), line.quantity(), null, null, null, line.unitCostCents(), line.note());
            movement(item.id(), "receipt", line.quantity(), balance, operationId, command.reason(), operationKey + ":m:" + item.id(), actor.id());
            totalQty += line.quantity();
        }
        audit(actor.id(), "inventory.receipt", operationId, null, Maps.of("lineCount", resolved.size(), "totalQuantity", totalQty), correlationId);
        evictCatalogCache();
        return operationResult(operationId, number, "receipt", "posted");
    }

    @Transactional
    public Map<String, Object> transfer(Transfer command, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        String operationKey = operationKey("transfer", actor, command.idempotencyKey());
        advisoryLock(operationKey);
        Map<String, Object> duplicate = duplicate(operationKey);
        if (duplicate != null) return duplicate;

        boolean destExists = Boolean.TRUE.equals(jdbc.sql("select exists(select 1 from warehouses where id=:id and status='active')")
            .param("id", command.destinationWarehouseId()).query(Boolean.class).single());
        if (!destExists) throw new ApiException(HttpStatus.NOT_FOUND, "WAREHOUSE_NOT_FOUND", "Không tìm thấy kho đích đang hoạt động.");

        List<TransferLine> lines = command.effectiveLines();
        if (lines.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EMPTY_LINES", "Phiếu điều chuyển cần ít nhất một mặt hàng.");
        }

        String sourceWhId = command.sourceWarehouseId();
        List<ResolvedTransferLine> resolved = new ArrayList<>();
        for (TransferLine line : lines) {
            if (line.quantity() <= 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_QTY", "Số lượng điều chuyển phải lớn hơn 0.");
            }
            Item source;
            if (line.sourceInventoryItemId() != null && !line.sourceInventoryItemId().isBlank()) {
                source = find(line.sourceInventoryItemId());
                if (sourceWhId == null || sourceWhId.isBlank()) sourceWhId = source.warehouseId();
                if (!source.warehouseId().equals(sourceWhId)) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WAREHOUSE_MISMATCH", "Mọi dòng trong phiếu chuyển phải cùng kho nguồn.");
                }
            } else {
                if (sourceWhId == null || sourceWhId.isBlank() || line.variantId() == null || line.variantId().isBlank()) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SOURCE_REQUIRED", "Cần chọn kho nguồn và biến thể cần chuyển.");
                }
                String itemId = jdbc.sql("select id from inventory_items where warehouse_id=:w and variant_id=:v")
                    .params(Map.of("w", sourceWhId, "v", line.variantId())).query(String.class).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Kho nguồn chưa có tồn kho cho biến thể này."));
                source = find(itemId);
            }
            if (source.warehouseId().equals(command.destinationWarehouseId())) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SAME_WAREHOUSE", "Kho nguồn và kho đích phải khác nhau.");
            }
            ensureInventoryItem(command.destinationWarehouseId(), source.variantId(), source.safetyStock(), source.reorderPoint());
            String destItemId = jdbc.sql("select id from inventory_items where warehouse_id=:w and variant_id=:v")
                .params(Map.of("w", command.destinationWarehouseId(), "v", source.variantId())).query(String.class).single();
            resolved.add(new ResolvedTransferLine(source.id(), destItemId, source.variantId(), line.quantity(), line.note()));
        }

        // Lock all involved inventory items in deterministic id order
        List<String> idsToLock = new ArrayList<>();
        for (ResolvedTransferLine line : resolved) {
            idsToLock.add(line.sourceItemId());
            idsToLock.add(line.destItemId());
        }
        Map<String, Item> lockedMap = new LinkedHashMap<>();
        idsToLock.stream().distinct().sorted().forEach(id -> lockedMap.put(id, lock(id)));

        String operationId = UUID.randomUUID().toString();
        String number = createOperation(operationId, "transfer", "in_transit", sourceWhId, command.destinationWarehouseId(), command.referenceNumber(), operationKey, command.reason(), command.notes(), actor.id(), Instant.now());

        int totalQty = 0;
        for (ResolvedTransferLine line : resolved) {
            Item source = lock(line.sourceItemId());
            Item dest = lock(line.destItemId());
            if (source.onHand() - source.reserved() < line.quantity()) {
                throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Kho nguồn không đủ tồn khả dụng cho biến thể " + source.variantId());
            }
            int sourceBalance = source.onHand() - line.quantity();
            updateBalance(source.id(), sourceBalance, source.reserved());
            jdbc.sql("update inventory_items set in_transit=in_transit+:qty,version=version+1,updated_at=now() where id=:id")
                .params(Map.of("qty", line.quantity(), "id", dest.id())).update();
            operationItem(operationId, source.variantId(), source.id(), dest.id(), line.quantity(), line.quantity(), null, null, null, line.note());
            movement(source.id(), "transfer_out", -line.quantity(), sourceBalance, operationId, command.reason(), operationKey + ":out:" + source.id(), actor.id());
            totalQty += line.quantity();
        }
        audit(actor.id(), "inventory.transfer.dispatch", operationId, null, Maps.of("lineCount", resolved.size(), "totalQuantity", totalQty, "status", "in_transit"), correlationId);
        evictCatalogCache();
        return operationResult(operationId, number, "transfer", "in_transit");
    }

    @Transactional
    public Map<String, Object> receiveTransfer(String operationId, ReceiveTransferCommand command, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        Map<String, Object> op = jdbc.sql("""
            select id,operation_number,type,status,source_warehouse_id,destination_warehouse_id,reason
            from inventory_operations where id=:id for update
            """).param("id", operationId).query((rsMap, rowNum) -> Maps.of(
                "id", rsMap.getString("id"),
                "number", rsMap.getString("operation_number"),
                "type", rsMap.getString("type"),
                "status", rsMap.getString("status"),
                "reason", rsMap.getString("reason")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OPERATION_NOT_FOUND", "Không tìm thấy phiếu điều chuyển."));

        if (!"transfer".equals(op.get("type"))) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NOT_TRANSFER", "Chứng từ này không phải phiếu điều chuyển.");
        }
        if (!"in_transit".equals(op.get("status"))) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_RECEIVED", "Phiếu điều chuyển đã được xác nhận nhận hàng trước đó.");
        }

        List<OperationItemRow> opItems = jdbc.sql("""
            select id,variant_id,source_inventory_item_id,destination_inventory_item_id,quantity
            from inventory_operation_items where operation_id=:id order by destination_inventory_item_id,id
            """).param("id", operationId).query((rs, rowNum) -> new OperationItemRow(
                rs.getString("id"), rs.getString("variant_id"),
                rs.getString("source_inventory_item_id"), rs.getString("destination_inventory_item_id"),
                rs.getInt("quantity")
            )).list();

        boolean hasDiscrepancy = false;
        for (OperationItemRow opItem : opItems) {
            ReceiveTransferLine supplied = command.items().stream()
                .filter(l -> (l.operationItemId() != null && l.operationItemId().equals(opItem.id()))
                    || (l.variantId() != null && l.variantId().equals(opItem.variantId())))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MISSING_LINE_RECEIPT", "Cần xác nhận số lượng thực nhận cho toàn bộ mặt hàng trong phiếu."));

            if (supplied.receivedQuantity() < 0 || supplied.damagedQuantity() < 0 || supplied.lostQuantity() < 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_QTY", "Số lượng nhận/hỏng/mất không hợp lệ.");
            }
            if (supplied.receivedQuantity() + supplied.damagedQuantity() + supplied.lostQuantity() != opItem.quantity()) {
                throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "RECEIPT_QUANTITY_MISMATCH",
                    "Tổng (Thực nhận + Hỏng + Mất) phải bằng số lượng xuất (" + opItem.quantity() + ")."
                );
            }
            if (supplied.damagedQuantity() > 0 || supplied.lostQuantity() > 0) {
                hasDiscrepancy = true;
            }

            Item dest = lock(opItem.destItemId());
            int newOnHand = dest.onHand() + supplied.receivedQuantity();
            jdbc.sql("""
                update inventory_items
                set on_hand=:onHand,in_transit=greatest(0,in_transit-:dispatched),version=version+1,updated_at=now()
                where id=:id
                """).params(Map.of("onHand", newOnHand, "dispatched", opItem.quantity(), "id", dest.id())).update();

            jdbc.sql("""
                update inventory_operation_items
                set received_quantity=:received,damaged_quantity=:damaged,lost_quantity=:lost,discrepancy_reason=:reason
                where id=:id
                """).params(Maps.of(
                    "received", supplied.receivedQuantity(),
                    "damaged", supplied.damagedQuantity(),
                    "lost", supplied.lostQuantity(),
                    "reason", supplied.discrepancyReason(),
                    "id", opItem.id()
                )).update();

            if (supplied.receivedQuantity() > 0) {
                movement(dest.id(), "transfer_in", supplied.receivedQuantity(), newOnHand, operationId,
                    "Nhập kho từ phiếu điều chuyển " + op.get("number"), operationId + ":rcv:" + opItem.id(), actor.id());
            }
            if (supplied.damagedQuantity() > 0) {
                movement(dest.id(), "transfer_damage", 0, newOnHand, operationId,
                    "Hỏng khi vận chuyển (" + supplied.damagedQuantity() + "): " + safeText(supplied.discrepancyReason(), "Chưa ghi rõ"),
                    operationId + ":dmg:" + opItem.id(), actor.id());
            }
            if (supplied.lostQuantity() > 0) {
                movement(dest.id(), "transfer_loss", 0, newOnHand, operationId,
                    "Thất lạc khi vận chuyển (" + supplied.lostQuantity() + "): " + safeText(supplied.discrepancyReason(), "Chưa ghi rõ"),
                    operationId + ":lost:" + opItem.id(), actor.id());
            }
        }

        String finalStatus = hasDiscrepancy ? "received_with_discrepancy" : "received";
        jdbc.sql("""
            update inventory_operations
            set status=:status,received_by=:actor,received_at=now(),posted_by=:actor,posted_at=now(),
                notes=coalesce(:notes,notes),updated_at=now()
            where id=:id
            """).params(Maps.of("status", finalStatus, "actor", actor.id(), "notes", command.notes(), "id", operationId)).update();

        audit(actor.id(), "inventory.transfer.receive", operationId, Maps.of("status", "in_transit"), Maps.of("status", finalStatus), correlationId);
        evictCatalogCache();
        return operationResult(operationId, String.valueOf(op.get("number")), "transfer", finalStatus);
    }

    @Transactional
    public Map<String, Object> stocktake(Stocktake command, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        String operationKey = operationKey("stocktake", actor, command.idempotencyKey());
        advisoryLock(operationKey);
        Map<String, Object> duplicate = duplicate(operationKey);
        if (duplicate != null) return duplicate;

        Item item = lock(command.inventoryItemId());
        if (command.actualQuantity() < 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_QTY", "Số đếm thực tế không được âm.");
        }
        int variance = command.actualQuantity() - item.onHand();
        String operationId = UUID.randomUUID().toString();
        String number = createOperation(operationId, "stocktake", "posted", item.warehouseId(), item.warehouseId(), command.referenceNumber(), operationKey, command.reason(), command.notes(), actor.id(), null);
        updateBalance(item.id(), command.actualQuantity(), item.reserved());
        operationItem(operationId, item.variantId(), item.id(), item.id(), variance, item.onHand(), command.actualQuantity(), variance, null, command.notes());
        movement(item.id(), "stocktake", variance, command.actualQuantity(), operationId, command.reason(), operationKey + ":movement", actor.id());

        String shortageId = null;
        if (command.actualQuantity() < item.reserved()) {
            int deficit = item.reserved() - command.actualQuantity();
            shortageId = UUID.randomUUID().toString();
            jdbc.sql("""
                insert into inventory_shortages(
                  id,inventory_item_id,operation_id,expected_on_hand,counted_on_hand,reserved_at_count,shortage_qty,status,confirmed_by
                ) values(:id,:itemId,:opId,:expected,:counted,:reserved,:shortage,'open',:actor)
                """).params(Maps.of(
                    "id", shortageId,
                    "itemId", item.id(),
                    "opId", operationId,
                    "expected", item.onHand(),
                    "counted", command.actualQuantity(),
                    "reserved", item.reserved(),
                    "shortage", deficit,
                    "actor", actor.id()
                )).update();

            List<ActiveResOrder> resOrders = jdbc.sql("""
                select r.id reservation_id,r.order_id,r.quantity,
                  (select fi.fulfillment_id from fulfillment_items fi where fi.reservation_id=r.id limit 1) fulfillment_id
                from inventory_reservations r
                where r.inventory_item_id=:itemId and r.status='active'
                order by r.created_at desc,r.id desc
                """).param("itemId", item.id()).query((rs, rowNum) -> new ActiveResOrder(
                    rs.getString("reservation_id"),
                    rs.getString("order_id"),
                    rs.getInt("quantity"),
                    rs.getString("fulfillment_id")
                )).list();

            int remainingDeficit = deficit;
            for (ActiveResOrder res : resOrders) {
                if (remainingDeficit <= 0) break;
                int affected = Math.min(res.quantity(), remainingDeficit);
                remainingDeficit -= affected;
                jdbc.sql("""
                    insert into inventory_shortage_orders(id,shortage_id,order_id,fulfillment_id,reserved_qty,shortage_qty,resolution_status)
                    values(:id,:shortageId,:orderId,:fulfillmentId,:reservedQty,:shortageQty,'pending')
                    on conflict(shortage_id,order_id) do update
                    set reserved_qty=inventory_shortage_orders.reserved_qty+:reservedQty,
                        shortage_qty=inventory_shortage_orders.shortage_qty+:shortageQty
                    """).params(Maps.of(
                        "id", UUID.randomUUID().toString(),
                        "shortageId", shortageId,
                        "orderId", res.orderId(),
                        "fulfillmentId", res.fulfillmentId(),
                        "reservedQty", res.quantity(),
                        "shortageQty", affected
                    )).update();
            }
        }

        audit(
            actor.id(),
            "inventory.stocktake",
            operationId,
            Maps.of("onHand", item.onHand(), "reserved", item.reserved()),
            Maps.of("onHand", command.actualQuantity(), "shortageId", shortageId),
            correlationId
        );
        evictCatalogCache();

        Map<String, Object> result = new LinkedHashMap<>(operationResult(operationId, number, "stocktake", "posted"));
        result.put("shortageDetected", shortageId != null);
        result.put("shortageId", shortageId);
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listShortages(String statusFilter) {
        String normStatus = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> shortages = jdbc.sql("""
            select s.id,s.inventory_item_id,s.operation_id,io.operation_number,
              w.id warehouse_id,w.code warehouse_code,w.name warehouse_name,
              pv.id variant_id,pv.sku,p.name product_name,pv.color,pv.size,
              s.expected_on_hand,s.counted_on_hand,s.reserved_at_count,s.shortage_qty,s.status,
              s.resolution_action,s.resolution_note,u_c.full_name confirmed_by_name,u_r.full_name resolved_by_name,
              extract(epoch from s.created_at)*1000 created_ms,
              extract(epoch from s.resolved_at)*1000 resolved_ms
            from inventory_shortages s
            join inventory_operations io on io.id=s.operation_id
            join inventory_items ii on ii.id=s.inventory_item_id
            join warehouses w on w.id=ii.warehouse_id
            join product_variants pv on pv.id=ii.variant_id
            join products p on p.id=pv.product_id
            left join users u_c on u_c.id=s.confirmed_by
            left join users u_r on u_r.id=s.resolved_by
            where (cast(:status as text) is null or s.status=cast(:status as text))
            order by case when s.status='open' then 0 else 1 end, s.created_at desc
            """).param("status", normStatus).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "inventoryItemId", rs.getString("inventory_item_id"),
                "operationId", rs.getString("operation_id"),
                "operationNumber", rs.getString("operation_number"),
                "warehouseId", rs.getString("warehouse_id"),
                "warehouseCode", rs.getString("warehouse_code"),
                "warehouseName", rs.getString("warehouse_name"),
                "variantId", rs.getString("variant_id"),
                "sku", rs.getString("sku"),
                "productName", rs.getString("product_name"),
                "color", rs.getString("color"),
                "size", rs.getString("size"),
                "expectedOnHand", rs.getInt("expected_on_hand"),
                "countedOnHand", rs.getInt("counted_on_hand"),
                "reservedAtCount", rs.getInt("reserved_at_count"),
                "shortageQty", rs.getInt("shortage_qty"),
                "status", rs.getString("status"),
                "resolutionAction", rs.getString("resolution_action"),
                "resolutionNote", rs.getString("resolution_note"),
                "confirmedByName", rs.getString("confirmed_by_name"),
                "resolvedByName", rs.getString("resolved_by_name"),
                "createdAt", number(rs, "created_ms"),
                "resolvedAt", number(rs, "resolved_ms")
            )).list();

        for (Map<String, Object> shortage : shortages) {
            List<Map<String, Object>> orders = jdbc.sql("""
                select iso.id,iso.order_id,o.order_number,o.email,o.status order_status,o.payment_status,
                  iso.fulfillment_id,iso.reserved_qty,iso.shortage_qty,iso.resolution_status,iso.resolution_note
                from inventory_shortage_orders iso
                join customer_orders o on o.id=iso.order_id
                where iso.shortage_id=:shortageId
                order by o.created_at desc
                """).param("shortageId", shortage.get("id")).query((rs, rowNum) -> Maps.of(
                    "id", rs.getString("id"),
                    "orderId", rs.getString("order_id"),
                    "orderNumber", rs.getString("order_number"),
                    "email", rs.getString("email"),
                    "orderStatus", rs.getString("order_status"),
                    "paymentStatus", rs.getString("payment_status"),
                    "fulfillmentId", rs.getString("fulfillment_id"),
                    "reservedQty", rs.getInt("reserved_qty"),
                    "shortageQty", rs.getInt("shortage_qty"),
                    "resolutionStatus", rs.getString("resolution_status"),
                    "resolutionNote", rs.getString("resolution_note")
                )).list();
            shortage.put("affectedOrders", orders);
        }
        return Maps.of("items", shortages, "total", shortages.size());
    }

    @Transactional
    public Map<String, Object> resolveShortage(String shortageId, ResolveShortageCommand cmd, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        String action = cmd.action().trim().toLowerCase(Locale.ROOT);
        if (!VALID_SHORTAGE_ACTIONS.contains(action)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SHORTAGE_ACTION", "Hành động xử lý thiếu hàng không hợp lệ.");
        }

        ShortageRow shortage = jdbc.sql("""
            select s.id,s.inventory_item_id,s.status,ii.warehouse_id,ii.variant_id
            from inventory_shortages s
            join inventory_items ii on ii.id=s.inventory_item_id
            where s.id=:id
            for update of s
            """).param("id", shortageId)
            .query((rs, rowNum) -> new ShortageRow(
                rs.getString("id"), rs.getString("inventory_item_id"), rs.getString("status"),
                rs.getString("warehouse_id"), rs.getString("variant_id")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SHORTAGE_NOT_FOUND", "Không tìm thấy phiếu thiếu hàng."));

        if ("resolved".equals(shortage.status())) {
            return Maps.of("id", shortageId, "status", "resolved");
        }

        if ("close_resolved".equals(action)) {
            jdbc.sql("""
                update inventory_shortage_orders
                set resolution_status='resolved_manual',resolution_note=coalesce(:note,resolution_note),updated_at=now()
                where shortage_id=:id and resolution_status='pending'
                """).params(Maps.of("id", shortageId, "note", cmd.note())).update();
            markShortageResolved(shortageId, action, cmd.note(), actor.id());
            audit(actor.id(), "inventory.shortage.resolve", shortageId, Maps.of("status", "open"), Maps.of("status", "resolved", "action", action), correlationId);
            evictCatalogCache();
            return Maps.of("id", shortageId, "status", "resolved");
        }

        ShortageOrderRow line = jdbc.sql("""
            select iso.id,iso.order_id,iso.fulfillment_id,iso.reserved_qty,iso.shortage_qty,o.order_number,o.email,o.status order_status,o.payment_status,o.shipping_address_json::text address_json
            from inventory_shortage_orders iso
            join customer_orders o on o.id=iso.order_id
            where iso.shortage_id=:shortageId
              and (cast(:orderId as text) is null or iso.order_id=cast(:orderId as text))
              and iso.resolution_status='pending'
            order by o.created_at desc
            limit 1
            for update of iso
            """).params(Maps.of("shortageId", shortageId, "orderId", cmd.orderId() == null || cmd.orderId().isBlank() ? null : cmd.orderId()))
            .query((rs, rowNum) -> new ShortageOrderRow(
                rs.getString("id"), rs.getString("order_id"), rs.getString("fulfillment_id"),
                rs.getInt("reserved_qty"), rs.getInt("shortage_qty"),
                rs.getString("order_number"), rs.getString("email"),
                rs.getString("order_status"), rs.getString("payment_status"), rs.getString("address_json")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_PENDING_ORDER", "Không có đơn hàng đang chờ xử lý trong thiếu hàng này."));

        if ("reallocate_warehouse".equals(action)) {
            String targetItemId = jdbc.sql("""
                select ii.id
                from inventory_items ii
                join warehouses w on w.id=ii.warehouse_id and w.status='active'
                where ii.variant_id=:variantId and ii.warehouse_id<>:srcWh
                  and (cast(:targetWh as text) is null or ii.warehouse_id=cast(:targetWh as text))
                  and (ii.on_hand-ii.reserved-ii.safety_stock)>=:needed
                order by (ii.on_hand-ii.reserved-ii.safety_stock) desc,w.code
                limit 1
                for update of ii
                """).params(Maps.of(
                    "variantId", shortage.variantId(),
                    "srcWh", shortage.warehouseId(),
                    "targetWh", cmd.targetWarehouseId() == null || cmd.targetWarehouseId().isBlank() ? null : cmd.targetWarehouseId(),
                    "needed", line.reservedQty()
                )).query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "NO_ALTERNATIVE_WAREHOUSE", "Không có kho thay thế nào đủ tồn bán khả dụng."));

            Item srcItem = lock(shortage.inventoryItemId());
            Item destItem = lock(targetItemId);

            Reservation res = jdbc.sql("""
                select id,inventory_item_id,order_id,quantity
                from inventory_reservations
                where order_id=:orderId and inventory_item_id=:itemId and status='active'
                limit 1 for update
                """).params(Map.of("orderId", line.orderId(), "itemId", srcItem.id()))
                .query((rs, rowNum) -> new Reservation(rs.getString("id"), rs.getString("inventory_item_id"), rs.getString("order_id"), rs.getInt("quantity")))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "RESERVATION_NOT_ACTIVE", "Giữ hàng của đơn này không còn ở trạng thái đang giữ."));

            int moveQty = res.quantity();
            updateBalance(srcItem.id(), srcItem.onHand(), Math.max(0, srcItem.reserved() - moveQty));
            updateBalance(destItem.id(), destItem.onHand(), destItem.reserved() + moveQty);
            jdbc.sql("update inventory_reservations set inventory_item_id=:destId where id=:id")
                .params(Map.of("destId", destItem.id(), "id", res.id())).update();

            if (line.fulfillmentId() != null) {
                String existingDestFulfillment = jdbc.sql("""
                    select id from fulfillments where order_id=:orderId and warehouse_id=:whId and status='pending' limit 1
                    """).params(Map.of("orderId", line.orderId(), "whId", destItem.warehouseId()))
                    .query(String.class).optional().orElse(null);

                String destFulfillmentId = existingDestFulfillment;
                if (destFulfillmentId == null) {
                    destFulfillmentId = UUID.randomUUID().toString();
                    String shp = "SHP-" + line.orderNumber().replaceFirst("^NET-", "") + "-R" + UUID.randomUUID().toString().substring(0, 3).toUpperCase(Locale.ROOT);
                    jdbc.sql("""
                        insert into fulfillments(id,shipment_number,order_id,warehouse_id,status,address_snapshot_json,estimated_delivery_at,idempotency_key)
                        values(:id,:shp,:orderId,:whId,'pending',cast(:addr as jsonb),now()+interval '3 days',:key)
                        """).params(Maps.of(
                            "id", destFulfillmentId, "shp", shp, "orderId", line.orderId(),
                            "whId", destItem.warehouseId(), "addr", line.addressJson(), "key", "realloc:" + line.id()
                        )).update();
                }
                jdbc.sql("update fulfillment_items set fulfillment_id=:destF where reservation_id=:resId")
                    .params(Map.of("destF", destFulfillmentId, "resId", res.id())).update();
            }

            movement(srcItem.id(), "reallocate_out", 0, srcItem.onHand(), line.orderId(), "Điều chuyển giữ chỗ do thiếu hàng kiểm kê", "realloc-out:" + line.id(), actor.id());
            movement(destItem.id(), "reallocate_in", 0, destItem.onHand(), line.orderId(), "Tiếp nhận giữ chỗ đơn " + line.orderNumber(), "realloc-in:" + line.id(), actor.id());

            jdbc.sql("update inventory_shortage_orders set resolution_status='reallocated',resolution_note=:note,updated_at=now() where id=:id")
                .params(Maps.of("note", safeText(cmd.note(), "Đã chuyển phân bổ sang kho thay thế"), "id", line.id())).update();
        } else if ("notify_customer_delay".equals(action)) {
            jdbc.sql("update inventory_shortage_orders set resolution_status='notified_delay',resolution_note=:note,updated_at=now() where id=:id")
                .params(Maps.of("note", safeText(cmd.note(), "Đã gửi thông báo chậm giao cho khách"), "id", line.id())).update();
            jdbc.sql("""
                insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
                values(:id,'order',:orderId,'inventory.shortage_delay_notice',cast(:payload as jsonb))
                """).params(Map.of(
                    "id", UUID.randomUUID().toString(),
                    "orderId", line.orderId(),
                    "payload", json(Maps.of("orderNumber", line.orderNumber(), "email", line.email(), "note", safeText(cmd.note(), "Đơn hàng có biến động tồn kho, dự kiến giao trễ 1-2 ngày.")))
                )).update();
        } else if ("cancel_and_notify".equals(action)) {
            if (Set.of("shipped", "delivered").contains(line.orderStatus())) {
                throw new ApiException(HttpStatus.CONFLICT, "ALREADY_SHIPPED", "Đơn hàng đã giao cho vận chuyển, không thể hủy.");
            }
            List<Reservation> orderRes = jdbc.sql("""
                select id,inventory_item_id,order_id,quantity from inventory_reservations
                where order_id=:orderId and status='active' order by inventory_item_id,id for update
                """).param("orderId", line.orderId())
                .query((rs, rowNum) -> new Reservation(rs.getString("id"), rs.getString("inventory_item_id"), rs.getString("order_id"), rs.getInt("quantity")))
                .list();
            for (Reservation r : orderRes) {
                Item lockedItem = lock(r.itemId());
                updateBalance(lockedItem.id(), lockedItem.onHand(), Math.max(0, lockedItem.reserved() - r.quantity()));
                jdbc.sql("update inventory_reservations set status='released',released_at=now() where id=:id").param("id", r.id()).update();
                movement(lockedItem.id(), "release", 0, lockedItem.onHand(), line.orderId(), "Hủy đơn do thiếu hàng thực tế", r.id() + ":shortage-cancel", actor.id());
            }
            String nextPayStatus = Set.of("paid", "authorized").contains(line.paymentStatus()) ? "refund_pending" : "cancelled";
            jdbc.sql("""
                update customer_orders set status='cancelled',payment_status=:payStatus,fulfillment_status='cancelled',cancelled_at=now(),updated_at=now()
                where id=:id
                """).params(Map.of("payStatus", nextPayStatus, "id", line.orderId())).update();
            jdbc.sql("""
                update fulfillments set status='cancelled',version=version+1,updated_at=now()
                where order_id=:orderId and status in ('pending','processing','ready_to_ship')
                """).param("orderId", line.orderId()).update();
            jdbc.sql("""
                insert into order_status_history(id,order_id,from_status,to_status,reason,actor_user_id)
                values(:id,:orderId,:fromStatus,'cancelled',:reason,:actor)
                """).params(Maps.of(
                    "id", UUID.randomUUID().toString(),
                    "orderId", line.orderId(),
                    "fromStatus", line.orderStatus(),
                    "reason", safeText(cmd.note(), "Hủy đơn do kiểm kê phát hiện thiếu hàng"),
                    "actor", actor.id()
                )).update();
            PromotionService promo = promotionProvider == null ? null : promotionProvider.getIfAvailable();
            if (promo != null) promo.releaseOrderPromotions(line.orderId());
            jdbc.sql("""
                insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
                values(:id,'order',:orderId,'order.cancelled',cast(:payload as jsonb))
                """).params(Map.of(
                    "id", UUID.randomUUID().toString(),
                    "orderId", line.orderId(),
                    "payload", json(Maps.of("orderNumber", line.orderNumber(), "email", line.email(), "reason", safeText(cmd.note(), "Thiếu hàng thực tế tại kho")))
                )).update();
            jdbc.sql("update inventory_shortage_orders set resolution_status='cancelled_order',resolution_note=:note,updated_at=now() where id=:id")
                .params(Maps.of("note", safeText(cmd.note(), "Đã hủy đơn và thông báo khách"), "id", line.id())).update();
        }

        long pendingCount = jdbc.sql("select count(*) from inventory_shortage_orders where shortage_id=:id and resolution_status='pending'")
            .param("id", shortageId).query(Long.class).single();
        if (pendingCount == 0) {
            markShortageResolved(shortageId, action, cmd.note(), actor.id());
        }
        audit(actor.id(), "inventory.shortage." + action, shortageId, Maps.of("orderId", line.orderId()), Maps.of("pendingRemaining", pendingCount), correlationId);
        evictCatalogCache();
        return Maps.of("id", shortageId, "status", pendingCount == 0 ? "resolved" : "open", "pendingRemaining", pendingCount);
    }

    private void markShortageResolved(String shortageId, String action, String note, String actorId) {
        jdbc.sql("""
            update inventory_shortages
            set status='resolved',resolution_action=:action,resolution_note=:note,resolved_by=:actor,resolved_at=now(),updated_at=now()
            where id=:id
            """).params(Maps.of("action", action, "note", note, "actor", actorId, "id", shortageId)).update();
    }

    @Transactional
    public Map<String, Object> adjust(Adjustment command, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        String operationKey = operationKey("adjustment", actor, command.idempotencyKey());
        advisoryLock(operationKey);
        Map<String, Object> duplicate = duplicate(operationKey);
        if (duplicate != null) return duplicate;
        Item item = lock(command.inventoryItemId());
        int balance = item.onHand() + command.quantityDelta();
        if (balance < item.reserved() || balance < 0) throw new ApiException(HttpStatus.CONFLICT, "INVALID_BALANCE", "Điều chỉnh làm tồn kho thấp hơn lượng đã giữ.");
        String operationId = UUID.randomUUID().toString();
        String number = createOperation(operationId, "adjustment", "posted", item.warehouseId(), item.warehouseId(), command.referenceNumber(), operationKey, command.reason(), command.notes(), actor.id(), null);
        updateBalance(item.id(), balance, item.reserved());
        operationItem(operationId, item.variantId(), item.id(), item.id(), command.quantityDelta(), item.onHand(), balance, command.quantityDelta(), null, command.notes());
        movement(item.id(), "manual_adjustment", command.quantityDelta(), balance, operationId, command.reason(), operationKey + ":movement", actor.id());
        audit(actor.id(), "inventory.adjust", operationId, Maps.of("onHand", item.onHand()), Maps.of("onHand", balance), correlationId);
        evictCatalogCache();
        return operationResult(operationId, number, "adjustment", "posted");
    }

    @Transactional
    public Map<String, Object> releaseExpired(AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        return releaseExpiredBatch(actor.id(), correlationId, true);
    }

    @Transactional
    public Map<String, Object> releaseExpiredSystem() {
        return releaseExpiredBatch(null, "scheduler:reservation-expiry", false);
    }

    private Map<String, Object> releaseExpiredBatch(String actorId, String correlationId, boolean auditEmptyBatch) {
        List<ExpiringOrder> expiringOrders = jdbc.sql("""
            select o.id,o.status from customer_orders o
            where ((o.status='pending_payment' and o.payment_status in ('pending','failed'))
              or (o.status in ('confirmed','processing','ready_to_ship') and o.payment_status='cod_pending'))
              and exists(select 1 from inventory_reservations r
                where r.order_id=o.id and r.status='active' and r.expires_at<now())
              and not exists(select 1 from inventory_reservations r
                where r.order_id=o.id and r.status='consumed')
              and not exists(select 1 from fulfillments f
                where f.order_id=o.id and f.status in ('shipped','delivered','returned'))
            order by o.id limit 200 for update of o skip locked
            """).query((rs, rowNum) -> new ExpiringOrder(rs.getString("id"), rs.getString("status"))).list();
        List<String> orders = expiringOrders.stream().map(ExpiringOrder::id).toList();
        List<Reservation> reservations = orders.isEmpty() ? List.of() : jdbc.sql("""
            select r.id,r.inventory_item_id,r.order_id,r.quantity from inventory_reservations r
            where r.order_id in (:orders) and r.status='active'
            order by r.inventory_item_id,r.id for update of r
            """).param("orders", orders)
            .query((rs, rowNum) -> new Reservation(rs.getString("id"),rs.getString("inventory_item_id"),rs.getString("order_id"),rs.getInt("quantity"))).list();
        for (Reservation reservation : reservations) {
            Item item = lock(reservation.itemId());
            int reserved = Math.max(0, item.reserved() - reservation.quantity());
            updateBalance(item.id(), item.onHand(), reserved);
            jdbc.sql("update inventory_reservations set status='expired',released_at=now() where id=:id").param("id", reservation.id()).update();
            movement(item.id(), "release", 0, item.onHand(), reservation.orderId(), "Nhả tồn do hết hạn giữ hàng", reservation.id() + ":release", actorId);
        }
        int cancelled = 0;
        for (ExpiringOrder order : expiringOrders) {
            String orderId = order.id();
            int updated = jdbc.sql("""
                update customer_orders set status='cancelled',payment_status='cancelled',
                  fulfillment_status='cancelled',cancelled_at=now(),updated_at=now()
                where id=:id and status=:previousStatus
                """).param("id", orderId).param("previousStatus", order.status()).update();
            cancelled += updated;
            if (updated == 1) {
                jdbc.sql("""
                    update payments set status='cancelled',updated_at=now()
                    where order_id=:orderId and status in ('pending','failed')
                    """).param("orderId", orderId).update();
                jdbc.sql("""
                    insert into order_status_history(id,order_id,from_status,to_status,reason,actor_user_id)
                    values(:id,:orderId,:previousStatus,'cancelled','Hết thời hạn giữ hàng',:actor)
                    """).params(Maps.of("id", UUID.randomUUID().toString(), "orderId", orderId, "previousStatus", order.status(), "actor", actorId)).update();
                List<FulfillmentExpiry> expiredFulfillments = jdbc.sql("""
                    select id,status from fulfillments
                    where order_id=:orderId and status in ('pending','processing','ready_to_ship','failed')
                    order by id for update
                    """).param("orderId", orderId).query((rs, rowNum) -> new FulfillmentExpiry(
                        rs.getString("id"),
                        rs.getString("status")
                    )).list();
                for (FulfillmentExpiry fulfillment : expiredFulfillments) {
                    jdbc.sql("""
                        update fulfillments set status='cancelled',version=version+1,updated_at=now()
                        where id=:id and status=:status
                        """).params(Map.of("id", fulfillment.id(), "status", fulfillment.status())).update();
                    jdbc.sql("""
                        insert into fulfillment_events(id,fulfillment_id,from_status,to_status,reason,actor_user_id,metadata_json)
                        values(:id,:fulfillmentId,:fromStatus,'cancelled','Hết thời hạn giữ hàng',:actor,cast(:metadata as jsonb))
                        """).params(Maps.of(
                            "id", UUID.randomUUID().toString(),
                            "fulfillmentId", fulfillment.id(),
                            "fromStatus", fulfillment.status(),
                            "actor", actorId,
                            "metadata", json(Map.of("source", "reservation-expiry"))
                        )).update();
                }
                jdbc.sql("""
                    insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload_json)
                    values(:id,'order',:orderId,'order.payment_expired',cast(:payload as jsonb))
                    """).params(Map.of("id", UUID.randomUUID().toString(), "orderId", orderId, "payload", json(Map.of("orderId", orderId)))).update();
                PromotionService promo = promotionProvider == null ? null : promotionProvider.getIfAvailable();
                if (promo != null) promo.releaseOrderPromotions(orderId);
            }
        }
        if (cancelled > 0 || !reservations.isEmpty()) {
            evictCatalogCache();
        }
        if (auditEmptyBatch || !reservations.isEmpty()) {
            audit(actorId, "inventory.release_expired", null, null, Maps.of("released", reservations.size(), "ordersCancelled", cancelled), correlationId);
        }
        return Maps.of("released", reservations.size(), "ordersCancelled", cancelled);
    }

    private void evictCatalogCache() {
        CacheManager cm = cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable();
        if (cm == null) return;
        Cache cache = cm.getCache("catalog");
        if (cache != null) cache.clear();
    }

    public String csv() {
        StringBuilder output = new StringBuilder("SKU,Sản phẩm,Kho,On hand,Reserved,In transit,Available,Safety stock,Reorder point\n");
        jdbc.sql("""
            select pv.sku,p.name,w.code,ii.on_hand,ii.reserved,ii.in_transit,ii.on_hand-ii.reserved available,ii.safety_stock,ii.reorder_point
            from inventory_items ii join product_variants pv on pv.id=ii.variant_id join products p on p.id=pv.product_id
            join warehouses w on w.id=ii.warehouse_id order by pv.sku,w.code
            """).query((rs, rowNum) -> {
                output.append(CsvExportHelper.cell(rs.getString("sku"))).append(',')
                    .append(CsvExportHelper.cell(rs.getString("name"))).append(',')
                    .append(CsvExportHelper.cell(rs.getString("code"))).append(',')
                    .append(rs.getInt("on_hand")).append(',')
                    .append(rs.getInt("reserved")).append(',')
                    .append(rs.getInt("in_transit")).append(',')
                    .append(rs.getInt("available")).append(',')
                    .append(rs.getInt("safety_stock")).append(',')
                    .append(rs.getInt("reorder_point")).append('\n');
                return 1;
            }).list();
        return output.toString();
    }

    private List<Map<String, Object>> queryOperations(String type, String status, int limit) {
        return jdbc.sql("""
            select io.id,io.operation_number,io.type,io.status,sw.name source_warehouse,dw.name destination_warehouse,
              io.reference_number,io.reason,count(ioi.id) item_count,coalesce(sum(abs(ioi.quantity)),0) total_quantity,
              extract(epoch from io.dispatched_at)*1000 dispatched_ms,
              extract(epoch from io.received_at)*1000 received_ms,
              extract(epoch from io.posted_at)*1000 posted_ms,
              extract(epoch from io.created_at)*1000 created_ms
            from inventory_operations io
            left join warehouses sw on sw.id=io.source_warehouse_id
            left join warehouses dw on dw.id=io.destination_warehouse_id
            left join inventory_operation_items ioi on ioi.operation_id=io.id
            where (cast(:type as text) is null or io.type=cast(:type as text))
              and (cast(:status as text) is null or io.status=cast(:status as text))
            group by io.id,sw.name,dw.name
            order by case when io.status='in_transit' then 0 else 1 end, io.created_at desc
            limit :limit
            """).params(Maps.of("type", type, "status", status, "limit", limit)).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "operationNumber", rs.getString("operation_number"),
                "type", rs.getString("type"),
                "status", rs.getString("status"),
                "sourceWarehouse", rs.getString("source_warehouse"),
                "destinationWarehouse", rs.getString("destination_warehouse"),
                "referenceNumber", rs.getString("reference_number"),
                "reason", rs.getString("reason"),
                "itemCount", rs.getLong("item_count"),
                "totalQuantity", rs.getLong("total_quantity"),
                "dispatchedAt", number(rs, "dispatched_ms"),
                "receivedAt", number(rs, "received_ms"),
                "postedAt", number(rs, "posted_ms"),
                "createdAt", number(rs, "created_ms")
            )).list();
    }

    private void ensureInventoryItem(String warehouseId, String variantId, int safetyStock, int reorderPoint) {
        jdbc.sql("""
            insert into inventory_items(id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point)
            values(:id,:warehouse,:variant,0,0,:safety,:reorder)
            on conflict(warehouse_id,variant_id) do nothing
            """).params(Map.of(
                "id", UUID.randomUUID().toString(),
                "warehouse", warehouseId,
                "variant", variantId,
                "safety", Math.max(0, safetyStock),
                "reorder", Math.max(0, reorderPoint)
            )).update();
    }

    private Item lock(String id) {
        return jdbc.sql("""
            select id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point,version
            from inventory_items where id=:id for update
            """).param("id", id).query((rs, rowNum) -> new Item(
                rs.getString("id"),rs.getString("warehouse_id"),rs.getString("variant_id"),rs.getInt("on_hand"),
                rs.getInt("reserved"),rs.getInt("safety_stock"),rs.getInt("reorder_point"),rs.getInt("version")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVENTORY_ITEM_NOT_FOUND", "Không tìm thấy dòng tồn kho."));
    }

    private Item find(String id) {
        return jdbc.sql("""
            select id,warehouse_id,variant_id,on_hand,reserved,safety_stock,reorder_point,version
            from inventory_items where id=:id
            """).param("id", id).query((rs, rowNum) -> new Item(
                rs.getString("id"),rs.getString("warehouse_id"),rs.getString("variant_id"),rs.getInt("on_hand"),
                rs.getInt("reserved"),rs.getInt("safety_stock"),rs.getInt("reorder_point"),rs.getInt("version")
            )).optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVENTORY_ITEM_NOT_FOUND", "Không tìm thấy dòng tồn kho."));
    }

    private String operationKey(String operation, AuthPrincipal actor, String suppliedKey) {
        return IdempotencyKeys.scoped("inventory:" + operation, "user:" + actor.id(), suppliedKey);
    }

    private void advisoryLock(String key) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(cast(:key as text), 0))")
            .param("key", key)
            .query((rs, rowNumber) -> Boolean.TRUE)
            .single();
    }

    private void updateBalance(String id, int onHand, int reserved) {
        jdbc.sql("update inventory_items set on_hand=:onHand,reserved=:reserved,version=version+1,updated_at=now() where id=:id")
            .params(Map.of("onHand", onHand, "reserved", reserved, "id", id)).update();
    }

    private String createOperation(String id,String type,String status,String source,String destination,String reference,String key,String reason,String notes,String actor,Instant dispatchedAt) {
        String number = operationNumber(type);
        jdbc.sql("""
            insert into inventory_operations(id,operation_number,type,status,source_warehouse_id,destination_warehouse_id,
              reference_number,idempotency_key,reason,notes,created_by,posted_by,dispatched_at,posted_at)
            values(:id,:number,:type,:status,:source,:destination,:reference,:key,:reason,:notes,:actor,
              case when :status='posted' then :actor else null end,
              :dispatchedAt,
              case when :status='posted' then now() else null end)
            """).params(Maps.of(
                "id", id, "number", number, "type", type, "status", status, "source", source, "destination", destination,
                "reference", reference, "key", key, "reason", reason, "notes", notes, "actor", actor,
                "dispatchedAt", dispatchedAt == null ? null : java.sql.Timestamp.from(dispatchedAt)
            )).update();
        return number;
    }

    private void operationItem(String operationId,String variantId,String sourceId,String destinationId,int quantity,Integer expected,Integer actual,Integer variance,Long cost,String note) {
        jdbc.sql("""
            insert into inventory_operation_items(id,operation_id,variant_id,source_inventory_item_id,destination_inventory_item_id,
              quantity,expected_quantity,actual_quantity,variance,unit_cost_cents,note)
            values(:id,:operation,:variant,:source,:destination,:quantity,:expected,:actual,:variance,:cost,:note)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(), "operation", operationId, "variant", variantId, "source", sourceId,
                "destination", destinationId, "quantity", quantity, "expected", expected, "actual", actual, "variance", variance, "cost", cost, "note", note
            )).update();
    }

    private void movement(String itemId,String type,int delta,int balance,String reference,String reason,String key,String actor) {
        jdbc.sql("""
            insert into inventory_movements(id,inventory_item_id,type,quantity_delta,balance_after,reference_type,reference_id,reason,idempotency_key,actor_user_id)
            values(:id,:item,:type,:delta,:balance,'inventory_operation',:reference,:reason,:key,:actor)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(), "item", itemId, "type", type, "delta", delta, "balance", balance,
                "reference", reference, "reason", reason, "key", key, "actor", actor
            )).update();
    }

    private void audit(String actor,String action,String entityId,Object before,Object after,String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,'inventory_operation',:entityId,cast(:before as jsonb),cast(:after as jsonb),:correlation)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(), "actor", actor, "action", action, "entityId", entityId,
                "before", json(before), "after", json(after), "correlation", correlationId == null ? UUID.randomUUID().toString() : correlationId
            )).update();
    }

    private Map<String, Object> duplicate(String key) {
        return jdbc.sql("select id,operation_number,type,status from inventory_operations where idempotency_key=:key")
            .param("key", key).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"), "operationNumber", rs.getString("operation_number"), "type", rs.getString("type"), "status", rs.getString("status"), "idempotentReplay", true
            )).optional().orElse(null);
    }

    private Map<String, Object> operationResult(String id,String number,String type,String status) {
        return Maps.of("id", id, "operationNumber", number, "type", type, "status", status);
    }

    private String operationNumber(String type) {
        String prefix = switch (type) { case "receipt" -> "RCV"; case "transfer" -> "TRF"; case "stocktake" -> "CNT"; default -> "ADJ"; };
        String date = DateTimeFormatter.BASIC_ISO_DATE.withZone(ZoneOffset.UTC).format(Instant.now());
        return prefix + "-" + date + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private String json(Object value) {
        if (value == null) return null;
        try { return objectMapper.writeValueAsString(value); }
        catch (JacksonException exception) { throw new IllegalStateException(exception); }
    }

    private Long number(ResultSet rs, String column) throws SQLException {
        java.math.BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.longValue();
    }

    private static String safeText(String val, String fallback) {
        return val == null || val.isBlank() ? fallback : val.trim();
    }

    private record Item(String id,String warehouseId,String variantId,int onHand,int reserved,int safetyStock,int reorderPoint,int version) {}
    private record Reservation(String id,String itemId,String orderId,int quantity) {}
    private record ActiveResOrder(String reservationId,String orderId,int quantity,String fulfillmentId) {}
    private record ExpiringOrder(String id, String status) {}
    private record FulfillmentExpiry(String id, String status) {}
    private record OperationItemRow(String id,String variantId,String sourceItemId,String destItemId,int quantity) {}
    private record ResolvedReceiptLine(String inventoryItemId,String variantId,int quantity,Long unitCostCents,String note) {}
    private record ResolvedTransferLine(String sourceItemId,String destItemId,String variantId,int quantity,String note) {}
    private record ShortageRow(String id,String inventoryItemId,String status,String warehouseId,String variantId) {}
    private record ShortageOrderRow(String id,String orderId,String fulfillmentId,int reservedQty,int shortageQty,String orderNumber,String email,String orderStatus,String paymentStatus,String addressJson) {}

    public record ReceiptLine(String inventoryItemId,String variantId,int quantity,Long unitCostCents,String note) {}
    public record Receipt(String warehouseId,String inventoryItemId,int quantity,Long unitCostCents,List<ReceiptLine> items,String referenceNumber,String idempotencyKey,String reason,String notes) {
        public Receipt(String warehouseId,String inventoryItemId,int quantity,Long unitCostCents,String referenceNumber,String idempotencyKey,String reason,String notes) {
            this(warehouseId, inventoryItemId, quantity, unitCostCents, null, referenceNumber, idempotencyKey, reason, notes);
        }
        List<ReceiptLine> effectiveLines() {
            if (items != null && !items.isEmpty()) return items;
            if (inventoryItemId != null && !inventoryItemId.isBlank() && quantity > 0) {
                return List.of(new ReceiptLine(inventoryItemId, null, quantity, unitCostCents, notes));
            }
            return List.of();
        }
    }

    public record TransferLine(String sourceInventoryItemId,String variantId,int quantity,String note) {}
    public record Transfer(String sourceWarehouseId,String sourceInventoryItemId,String destinationWarehouseId,int quantity,List<TransferLine> items,String referenceNumber,String idempotencyKey,String reason,String notes) {
        public Transfer(String sourceInventoryItemId,String destinationWarehouseId,int quantity,String referenceNumber,String idempotencyKey,String reason,String notes) {
            this(null, sourceInventoryItemId, destinationWarehouseId, quantity, null, referenceNumber, idempotencyKey, reason, notes);
        }
        List<TransferLine> effectiveLines() {
            if (items != null && !items.isEmpty()) return items;
            if (sourceInventoryItemId != null && !sourceInventoryItemId.isBlank() && quantity > 0) {
                return List.of(new TransferLine(sourceInventoryItemId, null, quantity, notes));
            }
            return List.of();
        }
    }

    public record ReceiveTransferLine(String operationItemId,String variantId,int receivedQuantity,int damagedQuantity,int lostQuantity,String discrepancyReason) {}
    public record ReceiveTransferCommand(List<ReceiveTransferLine> items,String notes) {}
    public record Stocktake(String inventoryItemId,int actualQuantity,String referenceNumber,String idempotencyKey,String reason,String notes) {}
    public record Adjustment(String inventoryItemId,int quantityDelta,String referenceNumber,String idempotencyKey,String reason,String notes) {}
    public record ResolveShortageCommand(String orderId,String action,String targetWarehouseId,String note) {}
}
