package vn.netfashion.commerce.cod;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.sql.Date;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.account.AccountService;
import vn.netfashion.commerce.auth.AuthPrincipal;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.Maps;

@Service
public class CodReconciliationService {
    private final JdbcClient jdbc;
    private final AccountService accounts;
    private final ObjectMapper objectMapper;

    public CodReconciliationService(JdbcClient jdbc, AccountService accounts, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void recordDeliveredCod(String fulfillmentId, String orderId, String carrier, long expectedCodCents) {
        String effectiveCarrier = carrier == null || carrier.isBlank() ? "NÉT Express" : carrier.trim();
        jdbc.sql("""
            insert into cod_collections(
              id,fulfillment_id,order_id,carrier,expected_cod_cents,collected_cod_cents,status,collected_at
            ) values(
              :id,:fid,:oid,:carrier,:expected,:expected,'collected_by_carrier',now()
            )
            on conflict(fulfillment_id) do update
            set carrier=:carrier,
                expected_cod_cents=:expected,
                collected_cod_cents=:expected,
                status=case when cod_collections.status='reconciled' then 'reconciled' else 'collected_by_carrier' end,
                collected_at=coalesce(cod_collections.collected_at, now()),
                updated_at=now()
            """).params(Maps.of(
                "id", "codcol-" + fulfillmentId,
                "fid", fulfillmentId,
                "oid", orderId,
                "carrier", effectiveCarrier,
                "expected", Math.max(0L, expectedCodCents)
            )).update();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listCollections(String statusFilter, String carrierFilter) {
        String status = statusFilter == null || statusFilter.isBlank() ? null : statusFilter.trim().toLowerCase(Locale.ROOT);
        String carrier = carrierFilter == null || carrierFilter.isBlank() ? null : carrierFilter.trim().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> items = jdbc.sql("""
            select c.id,c.fulfillment_id,f.shipment_number,c.order_id,o.order_number,o.email,o.payment_status,
              c.carrier,c.expected_cod_cents,c.collected_cod_cents,c.remitted_cod_cents,
              c.carrier_fee_cents,c.variance_cents,c.status,c.batch_id,b.batch_number,
              extract(epoch from c.collected_at)*1000 collected_ms,
              extract(epoch from c.reconciled_at)*1000 reconciled_ms
            from cod_collections c
            join fulfillments f on f.id=c.fulfillment_id
            join customer_orders o on o.id=c.order_id
            left join cod_reconciliation_batches b on b.id=c.batch_id
            where (cast(:status as text) is null or c.status=cast(:status as text))
              and (cast(:carrier as text) is null or lower(c.carrier)=cast(:carrier as text))
            order by case when c.status='collected_by_carrier' then 0 else 1 end, c.updated_at desc
            limit 200
            """).params(Maps.of("status", status, "carrier", carrier)).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "fulfillmentId", rs.getString("fulfillment_id"),
                "shipmentNumber", rs.getString("shipment_number"),
                "orderId", rs.getString("order_id"),
                "orderNumber", rs.getString("order_number"),
                "email", rs.getString("email"),
                "orderPaymentStatus", rs.getString("payment_status"),
                "carrier", rs.getString("carrier"),
                "expectedCodCents", rs.getLong("expected_cod_cents"),
                "collectedCodCents", rs.getLong("collected_cod_cents"),
                "remittedCodCents", rs.getLong("remitted_cod_cents"),
                "carrierFeeCents", rs.getLong("carrier_fee_cents"),
                "varianceCents", rs.getLong("variance_cents"),
                "status", rs.getString("status"),
                "batchId", rs.getString("batch_id"),
                "batchNumber", rs.getString("batch_number"),
                "collectedAt", number(rs, "collected_ms"),
                "reconciledAt", number(rs, "reconciled_ms")
            )).list();

        Map<String, Object> summary = jdbc.sql("""
            select
              coalesce(sum(expected_cod_cents) filter(where status='pending_collection'),0) pending_collection_cents,
              coalesce(sum(collected_cod_cents) filter(where status='collected_by_carrier'),0) collected_pending_remittance_cents,
              coalesce(sum(remitted_cod_cents) filter(where status='reconciled'),0) remitted_cents,
              coalesce(sum(carrier_fee_cents) filter(where status='reconciled'),0) carrier_fee_cents,
              coalesce(sum(variance_cents) filter(where status='reconciled'),0) variance_cents
            from cod_collections
            """).query((rs, rowNum) -> Maps.of(
                "pendingCollectionCents", rs.getLong("pending_collection_cents"),
                "collectedPendingRemittanceCents", rs.getLong("collected_pending_remittance_cents"),
                "remittedCents", rs.getLong("remitted_cents"),
                "carrierFeeCents", rs.getLong("carrier_fee_cents"),
                "varianceCents", rs.getLong("variance_cents")
            )).single();

        return Maps.of("items", items, "total", items.size(), "summary", summary);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listBatches() {
        List<Map<String, Object>> items = jdbc.sql("""
            select b.id,b.batch_number,b.carrier,b.expected_total_cents,b.collected_total_cents,
              b.remitted_total_cents,b.carrier_fee_cents,b.variance_cents,b.status,b.reference_number,b.notes,
              u.full_name created_by_name,
              extract(epoch from b.reconciled_at)*1000 reconciled_ms
            from cod_reconciliation_batches b
            left join users u on u.id=b.created_by
            order by b.reconciled_at desc
            limit 50
            """).query((rs, rowNum) -> Maps.of(
                "id", rs.getString("id"),
                "batchNumber", rs.getString("batch_number"),
                "carrier", rs.getString("carrier"),
                "expectedTotalCents", rs.getLong("expected_total_cents"),
                "collectedTotalCents", rs.getLong("collected_total_cents"),
                "remittedTotalCents", rs.getLong("remitted_total_cents"),
                "carrierFeeCents", rs.getLong("carrier_fee_cents"),
                "varianceCents", rs.getLong("variance_cents"),
                "status", rs.getString("status"),
                "referenceNumber", rs.getString("reference_number"),
                "notes", rs.getString("notes"),
                "createdByName", rs.getString("created_by_name"),
                "reconciledAt", number(rs, "reconciled_ms")
            )).list();
        return Maps.of("items", items, "total", items.size());
    }

    @Transactional
    public Map<String, Object> createBatch(CreateBatchCommand cmd, AuthPrincipal actor, String correlationId) {
        accounts.ensure(actor);
        if (cmd.collectionIds() == null || cmd.collectionIds().isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EMPTY_COD_COLLECTIONS", "Cần chọn ít nhất một kiện COD cần đối soát.");
        }

        List<CollectionRow> rows = jdbc.sql("""
            select id,fulfillment_id,order_id,carrier,expected_cod_cents,collected_cod_cents,status
            from cod_collections
            where id in (:ids)
            order by id
            for update
            """).param("ids", cmd.collectionIds()).query((rs, rowNum) -> new CollectionRow(
                rs.getString("id"), rs.getString("fulfillment_id"), rs.getString("order_id"),
                rs.getString("carrier"), rs.getLong("expected_cod_cents"), rs.getLong("collected_cod_cents"),
                rs.getString("status")
            )).list();

        if (rows.size() != cmd.collectionIds().size()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "COD_COLLECTION_NOT_FOUND", "Một số dòng thu hộ COD không tồn tại.");
        }
        if (rows.stream().anyMatch(r -> !"collected_by_carrier".equals(r.status()))) {
            throw new ApiException(HttpStatus.CONFLICT, "COD_ALREADY_RECONCILED", "Chỉ có thể đối soát các kiện ở trạng thái đã thu hộ bởi ĐVVC.");
        }

        long expectedTotal = rows.stream().mapToLong(CollectionRow::expectedCents).sum();
        long collectedTotal = rows.stream().mapToLong(CollectionRow::collectedCents).sum();
        long remittedTotal = cmd.remittedAmountCents();
        long carrierFeeTotal = Math.max(0L, cmd.carrierFeeCents());
        long varianceTotal = collectedTotal - remittedTotal - carrierFeeTotal;

        String batchId = UUID.randomUUID().toString();
        String batchNumber = "COD-" + DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC).format(Instant.now())
            + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        String batchStatus = varianceTotal == 0 ? "reconciled" : "reconciled_with_variance";
        String carrier = cmd.carrier() != null && !cmd.carrier().isBlank() ? cmd.carrier().trim() : rows.get(0).carrier();

        jdbc.sql("""
            insert into cod_reconciliation_batches(
              id,batch_number,carrier,expected_total_cents,collected_total_cents,remitted_total_cents,
              carrier_fee_cents,variance_cents,status,reference_number,notes,created_by,reconciled_at
            ) values(
              :id,:num,:carrier,:expected,:collected,:remitted,:fee,:variance,:status,:ref,:notes,:actor,now()
            )
            """).params(Maps.of(
                "id", batchId, "num", batchNumber, "carrier", carrier,
                "expected", expectedTotal, "collected", collectedTotal, "remitted", remittedTotal,
                "fee", carrierFeeTotal, "variance", varianceTotal,
                "status", batchStatus, "ref", cmd.referenceNumber(), "notes", cmd.notes(), "actor", actor.id()
            )).update();

        // Proportionally allocate carrier fee & remitted across selected collections
        long remLeft = remittedTotal;
        long feeLeft = carrierFeeTotal;
        for (int i = 0; i < rows.size(); i++) {
            CollectionRow r = rows.get(i);
            long lineFee = i == rows.size() - 1 || collectedTotal <= 0
                ? feeLeft
                : (carrierFeeTotal * r.collectedCents()) / collectedTotal;
            long lineRem = i == rows.size() - 1 || collectedTotal <= 0
                ? remLeft
                : (remittedTotal * r.collectedCents()) / collectedTotal;
            feeLeft -= lineFee;
            remLeft -= lineRem;
            long lineVar = r.collectedCents() - lineRem - lineFee;

            jdbc.sql("""
                update cod_collections
                set status='reconciled',remitted_cod_cents=:rem,carrier_fee_cents=:fee,
                    variance_cents=:var,batch_id=:batchId,reconciled_at=now(),updated_at=now()
                where id=:id
                """).params(Map.of(
                    "rem", lineRem, "fee", lineFee, "var", lineVar, "batchId", batchId, "id", r.id()
                )).update();
        }

        List<String> orderIds = rows.stream().map(CollectionRow::orderId).distinct().toList();
        for (String orderId : orderIds) {
            long openDeliveredOrPending = jdbc.sql("""
                select count(*) from fulfillments
                where order_id=:oid
                  and (status in ('pending','processing','ready_to_ship','shipped','failed')
                    or (status='delivered' and exists(
                      select 1 from cod_collections cc where cc.fulfillment_id=fulfillments.id and cc.status<>'reconciled'
                    )))
                """).param("oid", orderId).query(Long.class).single();
            if (openDeliveredOrPending == 0) {
                jdbc.sql("""
                    update payments
                    set status='succeeded',captured_at=coalesce(captured_at,now()),updated_at=now()
                    where order_id=:oid and method='cod' and status in ('pending','failed')
                    """).param("oid", orderId).update();
                jdbc.sql("""
                    update customer_orders
                    set payment_status='paid',updated_at=now()
                    where id=:oid and payment_status in ('cod_pending','cod_collected','failed')
                    """).param("oid", orderId).update();
            }
        }

        audit(actor.id(), "cod.batch.reconcile", batchId, null, Maps.of("batchNumber", batchNumber, "remittedTotalCents", remittedTotal, "varianceCents", varianceTotal), correlationId);
        return Maps.of(
            "id", batchId,
            "batchNumber", batchNumber,
            "status", batchStatus,
            "collectedTotalCents", collectedTotal,
            "remittedTotalCents", remittedTotal,
            "carrierFeeCents", carrierFeeTotal,
            "varianceCents", varianceTotal
        );
    }

    private void audit(String actorId, String action, String entityId, Object before, Object after, String correlationId) {
        jdbc.sql("""
            insert into audit_logs(id,actor_user_id,action,entity_type,entity_id,before_json,after_json,correlation_id)
            values(:id,:actor,:action,'cod_batch',:entityId,cast(:before as jsonb),cast(:after as jsonb),:corr)
            """).params(Maps.of(
                "id", UUID.randomUUID().toString(),
                "actor", actorId,
                "action", action,
                "entityId", entityId,
                "before", before == null ? null : toJson(before),
                "after", toJson(after),
                "corr", correlationId == null || correlationId.isBlank() ? UUID.randomUUID().toString() : correlationId
            )).update();
    }

    private String toJson(Object val) {
        try { return objectMapper.writeValueAsString(val); }
        catch (JacksonException e) { return "{}"; }
    }

    private Long number(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        java.math.BigDecimal v = rs.getBigDecimal(col);
        return v == null ? null : v.longValue();
    }

    public record CreateBatchCommand(List<String> collectionIds, String carrier, long remittedAmountCents, long carrierFeeCents, String referenceNumber, String notes) {}
    private record CollectionRow(String id, String fulfillmentId, String orderId, String carrier, long expectedCents, long collectedCents, String status) {}
}
