package vn.netfashion.commerce.admin.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.netfashion.commerce.admin.report.ReportDateRangePolicy.DateRange;
import vn.netfashion.commerce.admin.report.ReportDateRangePolicy.InvalidDateRangeException;
import vn.netfashion.commerce.common.ApiException;
import vn.netfashion.commerce.common.CsvExportHelper;
import vn.netfashion.commerce.common.Maps;

@Service
public class AdminReportService {
    private static final String ELIGIBLE_PAID_ORDER = """
        o.payment_status in ('paid', 'partially_refunded')
        and o.status not in ('cancelled', 'returned', 'refunded')
        """;

    private static final String ACTIVE_REVENUE_ORDER = """
        o.status not in ('cancelled')
        """;

    private final JdbcClient jdbc;

    public AdminReportService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview(String rawFrom, String rawTo) {
        DateRange range = resolveRange(rawFrom, rawTo);
        return new Overview(
            period(range),
            kpis(range),
            topProducts(range),
            salesDaily(range),
            paymentStatuses(range)
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> reconciliation(String rawFrom, String rawTo) {
        DateRange range = resolveRange(rawFrom, rawTo);
        Map<String, Object> rp = rangeParams(range);

        Map<String, Object> orderAgg = jdbc.sql("""
            select
              count(*) filter(where o.status<>'cancelled') active_orders,
              count(*) filter(where o.status='cancelled') cancelled_orders,
              coalesce(sum(o.subtotal_cents) filter(where o.status<>'cancelled'),0) gross_merchandise_cents,
              coalesce(sum(o.discount_total_cents) filter(where o.status<>'cancelled'),0) order_discount_cents,
              coalesce(sum(o.subtotal_cents-o.discount_total_cents) filter(where o.status<>'cancelled'),0) order_net_merchandise_cents,
              coalesce(sum(o.shipping_total_cents) filter(where o.status<>'cancelled'),0) shipping_fee_cents,
              coalesce(sum(o.grand_total_cents) filter(where o.status<>'cancelled'),0) gross_order_total_cents,
              coalesce(sum(o.grand_total_cents) filter(where o.status<>'cancelled' and o.payment_status in ('pending','cod_pending','failed')),0) uncollected_receivable_cents
            from customer_orders o
            where o.created_at>=:fromInclusive and o.created_at<:toExclusive
            """).params(rp).query((rs, rowNum) -> Maps.of(
                "activeOrders", rs.getLong("active_orders"),
                "cancelledOrders", rs.getLong("cancelled_orders"),
                "grossMerchandiseCents", rs.getLong("gross_merchandise_cents"),
                "orderDiscountCents", rs.getLong("order_discount_cents"),
                "orderNetMerchandiseCents", rs.getLong("order_net_merchandise_cents"),
                "shippingFeeCents", rs.getLong("shipping_fee_cents"),
                "grossOrderTotalCents", rs.getLong("gross_order_total_cents"),
                "uncollectedReceivableCents", rs.getLong("uncollected_receivable_cents")
            )).single();

        Map<String, Object> productAgg = jdbc.sql("""
            select
              coalesce(sum(oi.unit_price_cents*oi.quantity),0) item_gross_cents,
              coalesce(sum(oi.discount_cents),0) item_discount_cents,
              coalesce(sum(oi.total_cents),0) product_net_sales_cents
            from order_items oi
            join customer_orders o on o.id=oi.order_id
            where o.created_at>=:fromInclusive and o.created_at<:toExclusive
              and o.status<>'cancelled'
            """).params(rp).query((rs, rowNum) -> Maps.of(
                "itemGrossCents", rs.getLong("item_gross_cents"),
                "itemDiscountCents", rs.getLong("item_discount_cents"),
                "productNetSalesCents", rs.getLong("product_net_sales_cents")
            )).single();

        long collectedOnlineCents = jdbc.sql("""
            select coalesce(sum(p.amount_cents),0)
            from payments p
            join customer_orders o on o.id=p.order_id
            where coalesce(p.captured_at,p.created_at)>=:fromInclusive
              and coalesce(p.captured_at,p.created_at)<:toExclusive
              and p.method<>'cod'
              and p.status in ('succeeded','refunded')
            """).params(rp).query(Long.class).single();

        Map<String, Object> codAgg = jdbc.sql("""
            select
              coalesce(sum(collected_cod_cents) filter(where status='collected_by_carrier'),0) cod_pending_remittance_cents,
              coalesce(sum(remitted_cod_cents) filter(where status='reconciled' and reconciled_at>=:fromInclusive and reconciled_at<:toExclusive),0) cod_remitted_cents,
              coalesce(sum(carrier_fee_cents) filter(where status='reconciled' and reconciled_at>=:fromInclusive and reconciled_at<:toExclusive),0) cod_carrier_fee_cents,
              coalesce(sum(variance_cents) filter(where status='reconciled' and reconciled_at>=:fromInclusive and reconciled_at<:toExclusive),0) cod_variance_cents
            from cod_collections
            """).params(rp).query((rs, rowNum) -> Maps.of(
                "codPendingRemittanceCents", rs.getLong("cod_pending_remittance_cents"),
                "codRemittedCents", rs.getLong("cod_remitted_cents"),
                "codCarrierFeeCents", rs.getLong("cod_carrier_fee_cents"),
                "codVarianceCents", rs.getLong("cod_variance_cents")
            )).single();

        Map<String, Object> refundAgg = jdbc.sql("""
            select
              coalesce(sum(amount_cents) filter(where status='succeeded' and coalesce(processed_at,created_at)>=:fromInclusive and coalesce(processed_at,created_at)<:toExclusive),0) refunded_succeeded_cents,
              coalesce(sum(amount_cents) filter(where status in ('requested','approved','processing','failed')),0) refund_pending_cents
            from refunds
            """).params(rp).query((rs, rowNum) -> Maps.of(
                "refundedSucceededCents", rs.getLong("refunded_succeeded_cents"),
                "refundPendingCents", rs.getLong("refund_pending_cents")
            )).single();

        long returnedMerchandiseCents = jdbc.sql("""
            select coalesce(sum(rri.line_refund_cents),0)
            from return_request_items rri
            join return_requests rr on rr.id=rri.return_request_id
            where rr.status='completed' and rr.type='return_refund'
              and coalesce(rr.completed_at,rr.created_at)>=:fromInclusive
              and coalesce(rr.completed_at,rr.created_at)<:toExclusive
            """).params(rp).query(Long.class).single();

        long orderNet = (Long) orderAgg.get("orderNetMerchandiseCents");
        long productNet = (Long) productAgg.get("productNetSalesCents");
        long unexplainedVariance = orderNet - productNet;

        long promoDiscountCents = jdbc.sql("""
            select coalesce(sum(op.discount_cents),0)
            from order_promotions op
            join customer_orders o on o.id=op.order_id
            where o.created_at>=:fromInclusive and o.created_at<:toExclusive
              and o.status<>'cancelled' and op.status<>'released'
            """).params(rp).query(Long.class).single();
        long promoShippingDiscountCents = jdbc.sql("""
            select coalesce(sum(op.shipping_discount_cents),0)
            from order_promotions op
            join customer_orders o on o.id=op.order_id
            where o.created_at>=:fromInclusive and o.created_at<:toExclusive
              and o.status<>'cancelled' and op.status<>'released'
            """).params(rp).query(Long.class).single();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("period", period(range));
        result.put("ordersCount", orderAgg.get("activeOrders"));
        result.put("cancelledOrdersCount", orderAgg.get("cancelledOrders"));
        result.put("grossMerchandiseCents", productAgg.get("itemGrossCents"));
        result.put("itemDiscountCents", productAgg.get("itemDiscountCents"));
        result.put("netMerchandiseCents", orderNet);
        result.put("shippingFeeCents", orderAgg.get("shippingFeeCents"));
        result.put("grossOrderTotalCents", orderAgg.get("grossOrderTotalCents"));
        result.put("promoDiscountCents", promoDiscountCents);
        result.put("promoShippingDiscountCents", promoShippingDiscountCents);
        result.put("returnedMerchandiseCents", returnedMerchandiseCents);
        result.put("refundedSucceededCents", refundAgg.get("refundedSucceededCents"));
        result.put("refundPendingCents", refundAgg.get("refundPendingCents"));
        result.put("collectedOnlineCents", collectedOnlineCents);
        result.put("codCollectedPendingRemittanceCents", codAgg.get("codPendingRemittanceCents"));
        result.put("codRemittedCents", codAgg.get("codRemittedCents"));
        result.put("codCarrierFeeCents", codAgg.get("codCarrierFeeCents"));
        result.put("codVarianceCents", codAgg.get("codVarianceCents"));
        result.put("netCashCollectedCents", collectedOnlineCents + (Long) codAgg.get("codRemittedCents") - (Long) refundAgg.get("refundedSucceededCents"));
        result.put("uncollectedReceivableCents", orderAgg.get("uncollectedReceivableCents"));
        result.put("reconciliation", Maps.of(
            "productNetSalesCents", productNet,
            "orderNetMerchandiseCents", orderNet,
            "unexplainedVarianceCents", unexplainedVariance
        ));
        result.put("recognitionPolicy", "Doanh số hàng hóa và đơn hàng (tính trên đơn không hủy) ghi nhận theo ngày đặt đơn (Asia/Ho_Chi_Minh), đã phân bổ giảm giá xuống từng dòng sản phẩm để Doanh số thuần sản phẩm = Tiền hàng thuần trên đơn (chênh lệch = 0). Thu trực tuyến ghi nhận theo ngày thu tiền (captured_at); COD phân tách giữa ĐVVC đã thu hộ và tiền ĐVVC đã chuyển về cửa hàng (reconciled_at); hoàn tiền ghi nhận theo ngày hoàn thành công (processed_at).");
        result.put("dailySeries", salesDaily(range));
        result.put("topProducts", topProducts(range));
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] exportCsv(String rawFrom, String rawTo) {
        Map<String, Object> bridge = reconciliation(rawFrom, rawTo);
        Period p = (Period) bridge.get("period");
        @SuppressWarnings("unchecked")
        List<DailySales> daily = (List<DailySales>) bridge.get("dailySeries");

        List<String> headers = List.of(
            "Loại dòng", "Ngày / Chỉ tiêu", "Số đơn", "Đơn đã thu", "Số tiền (VND)", "Ghi chú"
        );
        List<List<Object>> rows = new ArrayList<>();
        rows.add(List.of("TỔNG HỢP KỲ", "Tiền hàng gộp (" + p.from() + " đến " + p.to() + ")", bridge.get("ordersCount"), "", bridge.get("grossMerchandiseCents"), "Tổng đơn giá × SL (không gồm đơn hủy)"));
        rows.add(List.of("TỔNG HỢP KỲ", "Giảm giá đã phân bổ sản phẩm", "", "", bridge.get("itemDiscountCents"), "Phân bổ tỷ lệ từ giảm giá đơn"));
        rows.add(List.of("TỔNG HỢP KỲ", "Tiền hàng thuần (Order Net)", "", "", bridge.get("netMerchandiseCents"), "Khớp tuyệt đối với Doanh số sản phẩm thuần"));
        rows.add(List.of("TỔNG HỢP KỲ", "Phí giao hàng thu khách", "", "", bridge.get("shippingFeeCents"), "Tách riêng khỏi tiền hàng"));
        rows.add(List.of("TỔNG HỢP KỲ", "Tổng giá trị đơn (Gross Order Total)", "", "", bridge.get("grossOrderTotalCents"), "Tiền hàng thuần + Phí giao hàng"));
        rows.add(List.of("DÒNG TIỀN", "Đã thu trực tuyến (MoMo/SePay/Mock)", "", "", bridge.get("collectedOnlineCents"), "Ghi nhận theo ngày captured_at"));
        rows.add(List.of("DÒNG TIỀN", "COD ĐVVC đã thu hộ · Chờ chuyển", "", "", bridge.get("codCollectedPendingRemittanceCents"), "Chưa tính vào tiền mặt thực nhận"));
        rows.add(List.of("DÒNG TIỀN", "COD ĐVVC đã chuyển về cửa hàng", "", "", bridge.get("codRemittedCents"), "Ghi nhận theo ngày đối soát lô COD"));
        rows.add(List.of("DÒNG TIỀN", "Đã hoàn tiền thành công", "", "", bridge.get("refundedSucceededCents"), "Ghi nhận theo ngày processed_at"));
        rows.add(List.of("ĐỐI SOÁT", "Chênh lệch sản phẩm <-> đơn hàng", "", "", ((Map<?, ?>) bridge.get("reconciliation")).get("unexplainedVarianceCents"), "Yêu cầu luôn bằng 0"));

        for (DailySales day : daily) {
            rows.add(List.of("CHI TIẾT NGÀY", day.date().toString(), day.orders(), day.paidOrders(), day.netRevenueCents(), "Asia/Ho_Chi_Minh"));
        }
        return CsvExportHelper.buildCsv(headers, rows);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Finance finance(String rawFrom, String rawTo, int page, int size) {
        DateRange range = resolveRange(rawFrom, rawTo);
        if (page < 1 || page > 100_000 || size < 1 || size > 100) {
            throw new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "INVALID_PAGINATION",
                "page phải từ 1 đến 100000 và size phải từ 1 đến 100."
            );
        }

        FinanceSummary summary = financeSummary(range);
        long offset = (long) (page - 1) * size;
        List<PaymentLedgerEntry> entries = paymentLedger(range, size, offset);
        long totalPages = summary.totalPayments() == 0
            ? 0
            : (summary.totalPayments() + size - 1L) / size;

        return new Finance(
            period(range),
            summary,
            paymentStatuses(range),
            entries,
            new Pagination(page, size, summary.totalPayments(), totalPages)
        );
    }

    private Kpis kpis(DateRange range) {
        String sql = """
            select
              count(*) total_orders,
              count(*) filter (where %s) paid_orders,
              coalesce(sum(o.grand_total_cents) filter (where %s), 0) net_revenue_cents,
              count(distinct o.user_id) filter (where %s and o.user_id is not null) paid_customers,
              coalesce((
                select sum(oi.quantity)
                from order_items oi
                join customer_orders sold on sold.id = oi.order_id
                where sold.created_at >= :fromInclusive
                  and sold.created_at < :toExclusive
                  and sold.payment_status in ('paid', 'partially_refunded')
                  and sold.status not in ('cancelled', 'returned', 'refunded')
              ), 0) items_sold
            from customer_orders o
            where o.created_at >= :fromInclusive
              and o.created_at < :toExclusive
            """.formatted(ELIGIBLE_PAID_ORDER, ELIGIBLE_PAID_ORDER, ELIGIBLE_PAID_ORDER);

        return jdbc.sql(sql)
            .params(rangeParams(range))
            .query((rs, rowNum) -> {
                long paidOrders = rs.getLong("paid_orders");
                long revenue = rs.getLong("net_revenue_cents");
                return new Kpis(
                    revenue,
                    rs.getLong("total_orders"),
                    paidOrders,
                    paidOrders == 0 ? 0 : revenue / paidOrders,
                    rs.getLong("items_sold"),
                    rs.getLong("paid_customers")
                );
            }).single();
    }

    private List<TopProduct> topProducts(DateRange range) {
        return jdbc.sql("""
            select
              p.id product_id,
              oi.product_name,
              sum(oi.quantity) quantity,
              sum(oi.total_cents) item_revenue_cents
            from order_items oi
            join customer_orders o on o.id = oi.order_id
            left join product_variants pv on pv.id = oi.variant_id
            left join products p on p.id = pv.product_id
            where o.created_at >= :fromInclusive
              and o.created_at < :toExclusive
              and %s
            group by p.id, oi.product_name
            order by quantity desc, item_revenue_cents desc, oi.product_name
            limit 10
            """.formatted(ACTIVE_REVENUE_ORDER)).params(rangeParams(range))
            .query((rs, rowNum) -> new TopProduct(
                rs.getString("product_id"),
                rs.getString("product_name"),
                rs.getLong("quantity"),
                rs.getLong("item_revenue_cents")
            )).list();
    }

    private List<DailySales> salesDaily(DateRange range) {
        return jdbc.sql("""
            with days as (
              select generate_series(
                cast(:fromDay as date),
                cast(:toDay as date),
                interval '1 day'
              )::date as report_day
            ), daily as (
              select
                (o.created_at at time zone 'Asia/Ho_Chi_Minh')::date as report_day,
                count(*) orders,
                count(*) filter (
                  where o.payment_status in ('paid', 'partially_refunded')
                    and o.status not in ('cancelled', 'returned', 'refunded')
                ) paid_orders,
                coalesce(sum(o.grand_total_cents) filter (
                  where o.payment_status in ('paid', 'partially_refunded')
                    and o.status not in ('cancelled', 'returned', 'refunded')
                ), 0) net_revenue_cents
              from customer_orders o
              where o.created_at >= :fromInclusive
                and o.created_at < :toExclusive
              group by (o.created_at at time zone 'Asia/Ho_Chi_Minh')::date
            )
            select
              days.report_day as day,
              coalesce(daily.orders, 0) orders,
              coalesce(daily.paid_orders, 0) paid_orders,
              coalesce(daily.net_revenue_cents, 0) net_revenue_cents
            from days
            left join daily on daily.report_day = days.report_day
            order by days.report_day
            """).params(Map.of(
                "fromDay", range.from(),
                "toDay", range.to(),
                "fromInclusive", timestamp(range.fromInclusive()),
                "toExclusive", timestamp(range.toExclusive())
            )).query((rs, rowNum) -> new DailySales(
                rs.getObject("day", LocalDate.class),
                rs.getLong("orders"),
                rs.getLong("paid_orders"),
                rs.getLong("net_revenue_cents")
            )).list();
    }

    private List<PaymentStatusTotal> paymentStatuses(DateRange range) {
        return jdbc.sql("""
            select status, count(*) payment_count, coalesce(sum(amount_cents), 0) amount_cents
            from payments
            where created_at >= :fromInclusive and created_at < :toExclusive
            group by status
            order by payment_count desc, status
            """).params(rangeParams(range))
            .query((rs, rowNum) -> new PaymentStatusTotal(
                rs.getString("status"),
                rs.getLong("payment_count"),
                rs.getLong("amount_cents")
            )).list();
    }

    private FinanceSummary financeSummary(DateRange range) {
        return jdbc.sql("""
            select
              count(*) total_payments,
              coalesce(sum(p.amount_cents), 0) recorded_amount_cents,
              count(*) filter (where p.status in ('succeeded', 'paid')) successful_payments,
              coalesce(sum(p.amount_cents - p.refunded_amount_cents) filter (
                where p.status in ('succeeded', 'paid')
                  and o.status not in ('cancelled', 'returned', 'refunded')
              ), 0) net_collected_cents,
              coalesce(sum(p.amount_cents) filter (
                where p.status in ('pending', 'authorized')
              ), 0) pending_or_authorized_cents,
              count(*) filter (where p.status = 'failed') failed_payments,
              count(*) filter (where p.refunded_amount_cents > 0 or p.status in ('partially_refunded', 'refunded')) refunded_payments,
              coalesce(sum(p.refunded_amount_cents), 0) payments_marked_refunded_cents
            from payments p
            join customer_orders o on o.id = p.order_id
            where p.created_at >= :fromInclusive and p.created_at < :toExclusive
            """).params(rangeParams(range))
            .query((rs, rowNum) -> new FinanceSummary(
                rs.getLong("total_payments"),
                rs.getLong("recorded_amount_cents"),
                rs.getLong("successful_payments"),
                rs.getLong("net_collected_cents"),
                rs.getLong("pending_or_authorized_cents"),
                rs.getLong("failed_payments"),
                rs.getLong("refunded_payments"),
                rs.getLong("payments_marked_refunded_cents")
            )).single();
    }

    private List<PaymentLedgerEntry> paymentLedger(DateRange range, int size, long offset) {
        return jdbc.sql("""
            select
              p.id,
              o.order_number,
              p.provider,
              p.method,
              p.status,
              p.amount_cents,
              p.currency,
              p.captured_at,
              p.created_at,
              p.updated_at
            from payments p
            join customer_orders o on o.id = p.order_id
            where p.created_at >= :fromInclusive and p.created_at < :toExclusive
            order by p.created_at desc, p.id desc
            limit :limit offset :offset
            """).params(Map.of(
                "fromInclusive", timestamp(range.fromInclusive()),
                "toExclusive", timestamp(range.toExclusive()),
                "limit", size,
                "offset", offset
            )).query(this::mapLedgerEntry).list();
    }

    private PaymentLedgerEntry mapLedgerEntry(ResultSet rs, int rowNum) throws SQLException {
        return new PaymentLedgerEntry(
            rs.getString("id"),
            rs.getString("order_number"),
            rs.getString("provider"),
            rs.getString("method"),
            rs.getString("status"),
            rs.getLong("amount_cents"),
            rs.getString("currency"),
            epoch(rs, "captured_at"),
            epoch(rs, "created_at"),
            epoch(rs, "updated_at")
        );
    }

    private Long epoch(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant().toEpochMilli();
    }

    private DateRange resolveRange(String rawFrom, String rawTo) {
        try {
            return ReportDateRangePolicy.resolve(rawFrom, rawTo);
        } catch (InvalidDateRangeException exception) {
            throw new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "INVALID_REPORT_RANGE",
                exception.getMessage(),
                Map.of(
                    "format", "yyyy-MM-dd",
                    "maxDays", ReportDateRangePolicy.MAX_DAYS,
                    "minimumDate", ReportDateRangePolicy.MINIMUM_DATE.toString()
                )
            );
        }
    }

    private Map<String, Object> rangeParams(DateRange range) {
        return Map.of(
            "fromInclusive", timestamp(range.fromInclusive()),
            "toExclusive", timestamp(range.toExclusive())
        );
    }

    private java.sql.Timestamp timestamp(java.time.Instant value) {
        return java.sql.Timestamp.from(value);
    }

    private Period period(DateRange range) {
        return new Period(
            range.from(),
            range.to(),
            range.days(),
            ReportDateRangePolicy.REPORTING_ZONE.getId()
        );
    }

    public record Overview(
        Period period,
        Kpis kpis,
        List<TopProduct> topProducts,
        List<DailySales> salesDaily,
        List<PaymentStatusTotal> paymentStatuses
    ) {}

    public record Finance(
        Period period,
        FinanceSummary summary,
        List<PaymentStatusTotal> paymentStatuses,
        List<PaymentLedgerEntry> ledger,
        Pagination pagination
    ) {}

    public record Period(LocalDate from, LocalDate to, int days, String timeZone) {}

    public record Kpis(
        long netRevenueCents,
        long orders,
        long paidOrders,
        long averageOrderValueCents,
        long itemsSold,
        long paidCustomers
    ) {}

    public record TopProduct(
        String productId,
        String productName,
        long quantity,
        long itemRevenueCents
    ) {}

    public record DailySales(
        LocalDate date,
        long orders,
        long paidOrders,
        long netRevenueCents
    ) {}

    public record PaymentStatusTotal(String status, long count, long amountCents) {}

    public record FinanceSummary(
        long totalPayments,
        long recordedAmountCents,
        long successfulPayments,
        long netCollectedCents,
        long pendingOrAuthorizedCents,
        long failedPayments,
        long refundedPayments,
        long paymentsMarkedRefundedCents
    ) {}

    public record PaymentLedgerEntry(
        String paymentId,
        String orderNumber,
        String provider,
        String method,
        String status,
        long amountCents,
        String currency,
        Long capturedAt,
        Long createdAt,
        Long updatedAt
    ) {}

    public record Pagination(int page, int size, long totalItems, long totalPages) {}
}
