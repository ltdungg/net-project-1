export type ShippingZone = {
  id: string;
  code: string;
  name: string;
  provinces: string[];
  serviceable: boolean;
  codSupported: boolean;
  standardFeeCents: number;
  expressFeeCents: number;
  expressSupported: boolean;
  etaMinDays: number;
  etaMaxDays: number;
  remoteSurchargeCents: number;
  status: 'active' | 'inactive';
  sortOrder: number;
};

export type PublicStoreSettings = {
  id: string;
  storeName: string;
  supportEmail: string;
  hotline: string;
  supportHours: string;
  storeAddress: string;
  instagramUrl: string | null;
  facebookUrl: string | null;
  freeShippingThresholdCents: number;
  standardShippingFeeCents: number;
  expressShippingFeeCents: number;
  standardEtaMinDays: number;
  standardEtaMaxDays: number;
  expressEtaMinDays: number;
  expressEtaMaxDays: number;
  returnWindowDays: number;
  returnPolicySummary: string;
  shippingPolicySummary: string;
  privacyPolicySummary: string;
  termsPolicySummary: string;
  careDefaultNote: string;
  codEnabled: boolean;
  maxDeliveryAttempts: number;
  redeliveryFeeCents: number;
  returnShippingFeeCents: number;
  version: number;
  updatedAt: string | null;
  shippingZones?: ShippingZone[];
};

export const DEFAULT_STORE_SETTINGS: PublicStoreSettings = {
  id: 'default',
  storeName: 'NÉT Fashion',
  supportEmail: 'hello@netfashion.vn',
  hotline: '1900 636 468',
  supportHours: '09:00–21:00',
  storeAddress: '42 Nguyễn Huệ, Quận 1, TP.HCM',
  instagramUrl: 'https://instagram.com/netfashion.vn',
  facebookUrl: 'https://facebook.com/netfashion.vn',
  freeShippingThresholdCents: 799000,
  standardShippingFeeCents: 35000,
  expressShippingFeeCents: 65000,
  standardEtaMinDays: 2,
  standardEtaMaxDays: 5,
  expressEtaMinDays: 1,
  expressEtaMaxDays: 2,
  returnWindowDays: 30,
  returnPolicySummary:
    'Hỗ trợ đổi size và trả hàng trong 30 ngày kể từ ngày nhận hàng nếu sản phẩm còn nguyên tem mác, chưa qua sử dụng và chưa giặt ủi.',
  shippingPolicySummary:
    'Miễn phí giao hàng tiêu chuẩn cho đơn từ 799.000đ.',
  privacyPolicySummary:
    'Thông tin cá nhân và lịch sử đơn hàng chỉ được sử dụng cho mục đích xử lý đơn, giao vận, đổi trả và hỗ trợ khách hàng.',
  termsPolicySummary:
    'Khi đặt hàng, khách hàng đồng ý với chính sách giá, tồn kho xác nhận theo thời điểm đặt và điều khoản đổi trả được lưu kèm đơn hàng.',
  careDefaultNote:
    'Vui lòng xem hướng dẫn bảo quản cụ thể theo chất liệu trên từng trang sản phẩm.',
  codEnabled: true,
  maxDeliveryAttempts: 3,
  redeliveryFeeCents: 20000,
  returnShippingFeeCents: 30000,
  version: 1,
  updatedAt: null,
  shippingZones: [],
};
