export type InventoryWarehouse = {
  id: string;
  code: string;
  name: string;
  address: string | null;
};

export type InventoryVariantOption = {
  id: string;
  sku: string;
  product: string;
  color: string;
  size: string;
};

export type InventoryRow = {
  id: string;
  warehouseId: string;
  warehouseCode: string;
  warehouseName: string;
  variantId: string;
  sku: string;
  product: string;
  size: string;
  color: string;
  onHand: number;
  reserved: number;
  inTransit: number;
  safetyStock: number;
  reorderPoint: number;
  available: number;
  atp: number;
  version: number;
  updatedAt: number;
};

export type InventoryOperationRow = {
  id: string;
  operationNumber: string;
  type: string;
  status: string;
  sourceWarehouse: string | null;
  destinationWarehouse: string | null;
  referenceNumber: string | null;
  reason: string;
  itemCount: number;
  totalQuantity: number;
  dispatchedAt: number | null;
  receivedAt: number | null;
  postedAt: number | null;
  createdAt: number;
};

export type InventoryOperationLine = {
  id: string;
  variantId: string;
  sku: string;
  productName: string;
  color: string;
  size: string;
  quantity: number;
  receivedQuantity: number | null;
  damagedQuantity: number;
  lostQuantity: number;
  discrepancyReason: string | null;
};

export type InventoryOperationDetail = {
  id: string;
  operationNumber: string;
  type: string;
  status: string;
  sourceWarehouseName: string | null;
  destinationWarehouseName: string | null;
  reason: string;
  notes: string | null;
  items: InventoryOperationLine[];
};

export type InventoryMovementRow = {
  id: string;
  sku: string;
  product: string;
  warehouseCode: string;
  type: string;
  quantityDelta: number;
  balanceAfter: number;
  reason: string;
  referenceId: string | null;
  createdAt: number;
};

export type ShortageAffectedOrder = {
  id: string;
  orderId: string;
  orderNumber: string;
  email: string;
  orderStatus: string;
  paymentStatus: string;
  fulfillmentId: string | null;
  reservedQty: number;
  shortageQty: number;
  resolutionStatus: string;
  resolutionNote: string | null;
};

export type InventoryShortageRow = {
  id: string;
  inventoryItemId: string;
  operationId: string;
  operationNumber: string;
  warehouseId: string;
  warehouseCode: string;
  warehouseName: string;
  variantId: string;
  sku: string;
  productName: string;
  color: string;
  size: string;
  expectedOnHand: number;
  countedOnHand: number;
  reservedAtCount: number;
  shortageQty: number;
  status: string;
  resolutionAction: string | null;
  resolutionNote: string | null;
  confirmedByName: string | null;
  resolvedByName: string | null;
  createdAt: number;
  resolvedAt: number | null;
  affectedOrders: ShortageAffectedOrder[];
};

export type InventoryDashboard = {
  summary: {
    totalOnHand: number;
    totalReserved: number;
    totalInTransit: number;
    totalAvailable: number;
    totalAtp: number;
    lowStock: number;
    outOfStock: number;
    skuCount: number;
    warehouseCount: number;
    openShortagesCount: number;
    inTransitTransfersCount: number;
  };
  warehouses: InventoryWarehouse[];
  items: InventoryRow[];
  variants: InventoryVariantOption[];
  operations: InventoryOperationRow[];
  movements: InventoryMovementRow[];
};

export function inventoryOperationNumber(type: string, now = new Date()) {
  const prefix: Record<string, string> = {
    receipt: 'RCV',
    transfer: 'TRF',
    stocktake: 'CNT',
    adjustment: 'ADJ',
  };
  const date = now.toISOString().slice(0, 10).replaceAll('-', '');
  return `${prefix[type] ?? 'INV'}-${date}-${crypto.randomUUID().slice(0, 6).toUpperCase()}`;
}

export function inventoryTypeLabel(type: string) {
  return (
    {
      receipt: 'Nhập kho',
      transfer: 'Chuyển kho',
      stocktake: 'Kiểm kê',
      adjustment: 'Điều chỉnh',
    }[type] ?? type
  );
}
