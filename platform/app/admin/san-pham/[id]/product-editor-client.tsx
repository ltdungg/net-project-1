'use client';

import { type SyntheticEvent, useCallback, useEffect, useState } from 'react';
import Image from 'next/image';
import Link from 'next/link';
import {
  ArrowDown,
  ArrowLeft,
  ArrowUp,
  CheckCircle2,
  ImagePlus,
  LoaderCircle,
  Plus,
  Save,
  Star,
  Trash2,
} from 'lucide-react';

import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import {
  type CatalogMedia,
  type CatalogProduct,
  type CatalogVariant,
  formatVnd,
  normalizeAssetUrl,
} from '@/lib/catalog-data';
import {
  CommerceApiError,
  commerceRaw,
  commerceRequest,
} from '@/lib/commerce-api-client';

type AdminProductDetail = CatalogProduct & {
  publishChecklist: {
    hasName: boolean;
    hasDescription: boolean;
    hasCategory: boolean;
    hasActivePricedVariant: boolean;
    hasMedia: boolean;
    readyToPublish: boolean;
    missingItems: string[];
  };
  options: {
    categories: { id: string; name: string; slug: string }[];
    warehouses: { id: string; code: string; name: string }[];
  };
};

type AdminMedia = CatalogMedia & { publicUrl?: string };

export function ProductEditorClient({
  productId,
  canManage,
}: {
  productId: string;
  canManage: boolean;
}) {
  const [tab, setTab] = useState<'info' | 'variants' | 'media'>('info');
  const [product, setProduct] = useState<AdminProductDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  // Editable metadata fields
  const [name, setName] = useState('');
  const [slug, setSlug] = useState('');
  const [subtitle, setSubtitle] = useState('');
  const [description, setDescription] = useState('');
  const [material, setMaterial] = useState('');
  const [categoryId, setCategoryId] = useState('');
  const [featured, setFeatured] = useState(false);
  const [careInstructions, setCareInstructions] = useState('');
  const [fitNotes, setFitNotes] = useState('');
  const [modelInfo, setModelInfo] = useState('');

  // Add variant form
  const [newSku, setNewSku] = useState('');
  const [newColor, setNewColor] = useState('');
  const [newColorHex, setNewColorHex] = useState('#243e34');
  const [newSize, setNewSize] = useState('M');
  const [newPrice, setNewPrice] = useState('790000');
  const [newCompareAt, setNewCompareAt] = useState('');
  const [newWarehouseId, setNewWarehouseId] = useState('');
  const [newOpeningStock, setNewOpeningStock] = useState('5');

  // Inline variant editor
  const [editingVariant, setEditingVariant] = useState<CatalogVariant | null>(
    null,
  );

  // Media upload
  const [mediaFile, setMediaFile] = useState<File | null>(null);
  const [mediaAlt, setMediaAlt] = useState('');
  const [mediaColor, setMediaColor] = useState('');
  const [mediaPrimary, setMediaPrimary] = useState(false);

  const hydrate = useCallback((detail: AdminProductDetail) => {
    setProduct(detail);
    setName(detail.name);
    setSlug(detail.slug);
    setSubtitle(detail.subtitle ?? '');
    setDescription(detail.description ?? '');
    setMaterial(detail.material ?? '');
    setCategoryId(detail.categoryId ?? detail.options.categories[0]?.id ?? '');
    setFeatured(Boolean(detail.featured));
    setCareInstructions(detail.careInstructions ?? '');
    setFitNotes(detail.fitNotes ?? '');
    setModelInfo(detail.modelInfo ?? '');
    setNewWarehouseId((prev) => prev || (detail.options.warehouses[0]?.id ?? ''));
  }, []);

  useEffect(() => {
    let active = true;
    commerceRequest<AdminProductDetail>(
      `/admin/products/${encodeURIComponent(productId)}`,
    )
      .then((res) => {
        if (!active) return;
        hydrate(res);
      })
      .catch((reason) => {
        if (!active) return;
        setError(
          reason instanceof CommerceApiError
            ? reason.message
            : 'Không thể tải chi tiết sản phẩm.',
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [productId, hydrate]);

  async function reload() {
    const res = await commerceRequest<AdminProductDetail>(
      `/admin/products/${encodeURIComponent(productId)}`,
    );
    hydrate(res);
  }

  async function saveInfo(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const updated = await commerceRequest<AdminProductDetail>(
        `/admin/products/${encodeURIComponent(productId)}`,
        {
          method: 'PATCH',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            name: name.trim(),
            slug: slug.trim(),
            subtitle: subtitle.trim(),
            description: description.trim(),
            material: material.trim(),
            categoryId: categoryId || null,
            featured,
            careInstructions: careInstructions.trim(),
            fitNotes: fitNotes.trim(),
            modelInfo: modelInfo.trim() || null,
          }),
        },
      );
      hydrate(updated);
      setNotice('Đã lưu thông tin chi tiết sản phẩm.');
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể lưu thông tin sản phẩm.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function changeStatus(
    nextStatus: 'draft' | 'active' | 'discontinued' | 'archived',
  ) {
    let reason = '';
    if (nextStatus === 'discontinued') {
      const promptVal = window.prompt(
        'Nhập lý do ngừng kinh doanh sản phẩm:',
        'Hết mùa / Ngừng sản xuất',
      );
      if (promptVal === null) return;
      reason = promptVal.trim();
    }
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const updated = await commerceRequest<AdminProductDetail>(
        `/admin/products/${encodeURIComponent(productId)}/status`,
        {
          method: 'PATCH',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ status: nextStatus, reason: reason || null }),
        },
      );
      hydrate(updated);
      setNotice(`Đã chuyển trạng thái sản phẩm sang "${nextStatus}".`);
    } catch (reasonErr) {
      setError(
        reasonErr instanceof CommerceApiError
          ? reasonErr.message
          : 'Không thể chuyển trạng thái sản phẩm.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function addVariant(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const updated = await commerceRequest<AdminProductDetail>(
        `/admin/products/${encodeURIComponent(productId)}/variants`,
        {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            sku: newSku.trim(),
            color: newColor.trim(),
            colorHex: newColorHex,
            size: newSize.trim(),
            priceCents: Number(newPrice),
            compareAtPriceCents: newCompareAt ? Number(newCompareAt) : null,
            costCents: null,
            status: 'active',
            warehouseId: newWarehouseId || null,
            openingStock: Number(newOpeningStock) || 0,
            safetyStock: 1,
            reorderPoint: 3,
          }),
        },
      );
      hydrate(updated);
      setNewSku('');
      setNotice('Đã thêm phiên bản màu/size mới.');
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể thêm phiên bản.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function saveVariantEdit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editingVariant) return;
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const updated = await commerceRequest<AdminProductDetail>(
        `/admin/products/${encodeURIComponent(productId)}/variants/${encodeURIComponent(editingVariant.id)}`,
        {
          method: 'PATCH',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            sku: editingVariant.sku,
            barcode: editingVariant.barcode ?? null,
            size: editingVariant.size,
            color: editingVariant.color,
            colorHex: editingVariant.colorHex,
            priceCents: Number(editingVariant.priceCents),
            compareAtPriceCents: editingVariant.compareAtPriceCents
              ? Number(editingVariant.compareAtPriceCents)
              : null,
            costCents: editingVariant.costCents
              ? Number(editingVariant.costCents)
              : null,
            status: editingVariant.status ?? 'active',
            openingStock: 0,
            safetyStock: 0,
            reorderPoint: 0,
          }),
        },
      );
      hydrate(updated);
      setEditingVariant(null);
      setNotice('Đã cập nhật phiên bản.');
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể cập nhật phiên bản.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function removeVariant(variantId: string) {
    if (!window.confirm('Xóa phiên bản này?')) return;
    setSaving(true);
    setError('');
    try {
      const updated = await commerceRequest<AdminProductDetail>(
        `/admin/products/${encodeURIComponent(productId)}/variants/${encodeURIComponent(variantId)}`,
        { method: 'DELETE' },
      );
      hydrate(updated);
      setNotice('Đã xóa phiên bản.');
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể xóa phiên bản.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function uploadMedia(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!mediaFile) return;
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const form = new FormData();
      form.set('file', mediaFile);
      const upRes = await commerceRaw('/admin/uploads', {
        method: 'POST',
        body: form,
      });
      const upJson = (await upRes.json()) as {
        data?: { key?: string; url?: string };
        error?: { message?: string };
      };
      if (!upRes.ok || !upJson.data?.key || !upJson.data.url) {
        throw new Error(upJson.error?.message ?? 'Tải tệp ảnh thất bại.');
      }
      await commerceRequest(
        `/admin/products/${encodeURIComponent(productId)}/media`,
        {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            storageKey: upJson.data.key,
            publicUrl: upJson.data.url,
            altText: mediaAlt.trim() || name || 'Ảnh sản phẩm',
            color: mediaColor.trim() || null,
            isPrimary: mediaPrimary,
          }),
        },
      );
      setMediaFile(null);
      setMediaAlt('');
      await reload();
      setNotice('Đã tải lên và gắn ảnh vào sản phẩm.');
    } catch (reason) {
      setError(
        reason instanceof Error ? reason.message : 'Chưa thể tải lên ảnh.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function setPrimaryMedia(mediaId: string) {
    setSaving(true);
    setError('');
    try {
      await commerceRequest(
        `/admin/products/${encodeURIComponent(productId)}/media/${encodeURIComponent(mediaId)}`,
        {
          method: 'PATCH',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ isPrimary: true }),
        },
      );
      await reload();
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể đặt ảnh đại diện.',
      );
    } finally {
      setSaving(false);
    }
  }

  async function moveMedia(index: number, delta: -1 | 1) {
    const list = [...(product?.media ?? [])];
    const target = index + delta;
    if (target < 0 || target >= list.length) return;
    const temp = list[index]!;
    list[index] = list[target]!;
    list[target] = temp;
    setSaving(true);
    try {
      await commerceRequest(
        `/admin/products/${encodeURIComponent(productId)}/media/reorder`,
        {
          method: 'PUT',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ mediaIds: list.map((m) => m.id) }),
        },
      );
      await reload();
    } finally {
      setSaving(false);
    }
  }

  async function deleteMedia(mediaId: string) {
    if (!window.confirm('Gỡ ảnh này khỏi sản phẩm?')) return;
    setSaving(true);
    setError('');
    try {
      await commerceRequest(
        `/admin/products/${encodeURIComponent(productId)}/media/${encodeURIComponent(mediaId)}`,
        { method: 'DELETE' },
      );
      await reload();
      setNotice('Đã gỡ ảnh khỏi sản phẩm.');
    } catch (reason) {
      setError(
        reason instanceof CommerceApiError
          ? reason.message
          : 'Không thể gỡ ảnh.',
      );
    } finally {
      setSaving(false);
    }
  }

  if (loading) {
    return (
      <div className="flex min-h-64 items-center justify-center rounded-2xl bg-card p-10">
        <LoaderCircle className="size-6 animate-spin text-accent" />
      </div>
    );
  }

  if (!product) {
    return (
      <div className="rounded-2xl bg-card p-6 text-sm text-destructive">
        {error || 'Không tìm thấy sản phẩm.'}
      </div>
    );
  }

  const checklist = product.publishChecklist;
  const mediaList: AdminMedia[] = (product.media ?? []).map((m) => ({
    ...m,
    url: normalizeAssetUrl(m.url) ?? '/product-atlas.png',
  }));
  const uniqueColors = Array.from(
    new Set((product.variants ?? []).map((v) => v.color)),
  );

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <Link
          href="/admin/san-pham"
          className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground"
        >
          <ArrowLeft className="size-4" /> Quay lại danh sách sản phẩm
        </Link>
        <div className="flex flex-wrap items-center gap-2">
          <Badge variant="secondary" className="uppercase">
            Trạng thái: {product.status}
          </Badge>
          {canManage ? (
            <>
              {product.status !== 'active' ? (
                <Button
                  size="sm"
                  className="rounded-full"
                  disabled={saving || !checklist.readyToPublish}
                  onClick={() => void changeStatus('active')}
                >
                  Công bố bán
                </Button>
              ) : null}
              {product.status === 'active' ? (
                <Button
                  size="sm"
                  variant="outline"
                  className="rounded-full"
                  disabled={saving}
                  onClick={() => void changeStatus('discontinued')}
                >
                  Ngừng kinh doanh
                </Button>
              ) : null}
              {product.status !== 'archived' ? (
                <Button
                  size="sm"
                  variant="outline"
                  className="rounded-full"
                  disabled={saving}
                  onClick={() => void changeStatus('archived')}
                >
                  Lưu trữ
                </Button>
              ) : (
                <Button
                  size="sm"
                  variant="outline"
                  className="rounded-full"
                  disabled={saving}
                  onClick={() => void changeStatus('draft')}
                >
                  Khôi phục về Nháp
                </Button>
              )}
            </>
          ) : null}
        </div>
      </div>

      {!checklist.readyToPublish ? (
        <div className="rounded-2xl border border-amber-200 bg-amber-50 p-4 text-xs text-amber-950">
          <strong>Điều kiện cần bổ sung trước khi công bố bán:</strong>{' '}
          {checklist.missingItems.join(' · ')}
        </div>
      ) : null}

      {error ? (
        <div
          role="alert"
          className="rounded-2xl border border-destructive/30 bg-destructive/8 p-4 text-sm text-destructive"
        >
          {error}
        </div>
      ) : null}
      {notice ? (
        <div className="flex items-center gap-2 rounded-2xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-900">
          <CheckCircle2 className="size-4 text-emerald-700" />
          <span>{notice}</span>
        </div>
      ) : null}

      <div className="flex flex-wrap gap-2">
        {[
          ['info', 'Thông tin & Bảo quản'],
          ['variants', `Phiên bản Màu & Size (${product.variants.length})`],
          ['media', `Thư viện ảnh (${mediaList.length})`],
        ].map(([key, label]) => (
          <Button
            key={key}
            type="button"
            variant={tab === key ? 'default' : 'outline'}
            className="rounded-full"
            onClick={() => setTab(key as 'info' | 'variants' | 'media')}
          >
            {label}
          </Button>
        ))}
      </div>

      {tab === 'info' ? (
        <form
          onSubmit={saveInfo}
          className="grid gap-6 rounded-2xl bg-card p-6 shadow-sm lg:grid-cols-2"
        >
          <div className="space-y-4">
            <div>
              <Label>Tên sản phẩm *</Label>
              <Input
                value={name}
                disabled={!canManage}
                onChange={(e) => setName(e.target.value)}
                required
                className="mt-1.5"
              />
            </div>
            <div>
              <Label>Slug *</Label>
              <Input
                value={slug}
                disabled={!canManage}
                onChange={(e) => setSlug(e.target.value)}
                required
                pattern="[a-z0-9-]+"
                className="mt-1.5 font-mono"
              />
            </div>
            <div>
              <Label>Mô tả ngắn</Label>
              <Input
                value={subtitle}
                disabled={!canManage}
                onChange={(e) => setSubtitle(e.target.value)}
                className="mt-1.5"
              />
            </div>
            <div>
              <Label>Danh mục chính</Label>
              <select
                value={categoryId}
                disabled={!canManage}
                onChange={(e) => setCategoryId(e.target.value)}
                className="mt-1.5 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
              >
                {product.options.categories.map((cat) => (
                  <option key={cat.id} value={cat.id}>
                    {cat.name}
                  </option>
                ))}
              </select>
            </div>
            <div>
              <Label>Mô tả chi tiết *</Label>
              <Textarea
                rows={5}
                value={description}
                disabled={!canManage}
                onChange={(e) => setDescription(e.target.value)}
                required
                minLength={20}
                className="mt-1.5"
              />
            </div>
          </div>

          <div className="space-y-4">
            <div>
              <Label>Chất liệu</Label>
              <Input
                value={material}
                disabled={!canManage}
                onChange={(e) => setMaterial(e.target.value)}
                className="mt-1.5"
              />
            </div>
            <div>
              <Label>Hướng dẫn bảo quản riêng</Label>
              <Textarea
                rows={3}
                value={careInstructions}
                disabled={!canManage}
                onChange={(e) => setCareInstructions(e.target.value)}
                className="mt-1.5"
              />
            </div>
            <div>
              <Label>Ghi chú phom dáng & tư vấn size</Label>
              <Textarea
                rows={2}
                value={fitNotes}
                disabled={!canManage}
                onChange={(e) => setFitNotes(e.target.value)}
                className="mt-1.5"
              />
            </div>
            <div>
              <Label>Thông số người mẫu (để trống nếu không áp dụng)</Label>
              <Input
                value={modelInfo}
                disabled={!canManage}
                onChange={(e) => setModelInfo(e.target.value)}
                className="mt-1.5"
              />
            </div>
            <div className="flex items-center justify-between rounded-xl border border-border p-3.5">
              <div>
                <p className="text-sm font-medium">Sản phẩm nổi bật</p>
                <p className="text-xs text-muted-foreground">
                  Hiển thị ưu tiên khi lọc Nổi bật
                </p>
              </div>
              <Switch
                checked={featured}
                disabled={!canManage}
                onCheckedChange={setFeatured}
              />
            </div>
            {canManage ? (
              <Button
                type="submit"
                disabled={saving}
                className="w-full rounded-full"
              >
                {saving ? (
                  <LoaderCircle className="size-4 animate-spin" />
                ) : (
                  <Save className="size-4" />
                )}
                Lưu thay đổi
              </Button>
            ) : null}
          </div>
        </form>
      ) : null}

      {tab === 'variants' ? (
        <div className="space-y-6">
          <section className="rounded-2xl bg-card p-6 shadow-sm">
            <h2 className="font-heading text-2xl font-semibold">
              Danh sách phiên bản
            </h2>
            <div className="mt-4 overflow-x-auto">
              <table className="w-full min-w-[780px] text-left text-sm">
                <thead className="bg-secondary/70 text-xs text-muted-foreground">
                  <tr>
                    <th className="rounded-l-xl px-3 py-2.5">SKU</th>
                    <th className="px-3 py-2.5">Màu sắc</th>
                    <th className="px-3 py-2.5">Size</th>
                    <th className="px-3 py-2.5">Giá bán</th>
                    <th className="px-3 py-2.5">Khả dụng (ATP)</th>
                    <th className="px-3 py-2.5">Trạng thái</th>
                    <th className="rounded-r-xl px-3 py-2.5 text-right">
                      Thao tác
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {product.variants.map((v) => (
                    <tr key={v.id} className="border-b border-border">
                      <td className="px-3 py-3 font-mono text-xs">{v.sku}</td>
                      <td className="px-3 py-3">
                        <span className="inline-flex items-center gap-2">
                          <span
                            className="size-3.5 rounded-full border border-black/15"
                            style={{ backgroundColor: v.colorHex }}
                          />
                          {v.color}
                        </span>
                      </td>
                      <td className="px-3 py-3 font-semibold">{v.size}</td>
                      <td className="px-3 py-3">
                        {formatVnd(v.priceCents)}
                        {v.compareAtPriceCents ? (
                          <span className="ml-1.5 text-xs text-muted-foreground line-through">
                            {formatVnd(v.compareAtPriceCents)}
                          </span>
                        ) : null}
                      </td>
                      <td className="px-3 py-3">
                        {v.available}{' '}
                        <span className="text-xs text-muted-foreground">
                          (tổng {v.onHand ?? v.available}, giữ {v.reserved ?? 0})
                        </span>
                      </td>
                      <td className="px-3 py-3">
                        <Badge variant="outline">{v.status ?? 'active'}</Badge>
                      </td>
                      <td className="px-3 py-3 text-right">
                        {canManage ? (
                          <div className="flex justify-end gap-1.5">
                            <Button
                              size="sm"
                              variant="outline"
                              onClick={() => setEditingVariant({ ...v })}
                            >
                              Sửa
                            </Button>
                            <Button
                              size="sm"
                              variant="ghost"
                              onClick={() => void removeVariant(v.id)}
                              aria-label={`Xóa ${v.sku}`}
                            >
                              <Trash2 className="size-4 text-destructive" />
                            </Button>
                          </div>
                        ) : null}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>

          {editingVariant && canManage ? (
            <form
              onSubmit={saveVariantEdit}
              className="rounded-2xl border-2 border-primary/20 bg-card p-6 shadow-sm"
            >
              <h3 className="font-heading text-xl font-semibold">
                Chỉnh sửa phiên bản {editingVariant.sku}
              </h3>
              <div className="mt-4 grid gap-4 sm:grid-cols-4">
                <div>
                  <Label>SKU</Label>
                  <Input
                    value={editingVariant.sku}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        sku: e.target.value,
                      })
                    }
                    className="mt-1"
                    required
                  />
                </div>
                <div>
                  <Label>Màu</Label>
                  <Input
                    value={editingVariant.color}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        color: e.target.value,
                      })
                    }
                    className="mt-1"
                    required
                  />
                </div>
                <div>
                  <Label>Size</Label>
                  <Input
                    value={editingVariant.size}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        size: e.target.value,
                      })
                    }
                    className="mt-1"
                    required
                  />
                </div>
                <div>
                  <Label>Trạng thái</Label>
                  <select
                    value={editingVariant.status ?? 'active'}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        status: e.target.value,
                      })
                    }
                    className="mt-1 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                  >
                    <option value="active">Đang bán</option>
                    <option value="inactive">Tạm ẩn</option>
                    <option value="discontinued">Ngừng bán</option>
                    <option value="archived">Lưu trữ</option>
                  </select>
                </div>
                <div>
                  <Label>Giá bán (VND)</Label>
                  <Input
                    type="number"
                    min={1000}
                    value={editingVariant.priceCents}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        priceCents: Number(e.target.value) || 0,
                      })
                    }
                    className="mt-1"
                    required
                  />
                </div>
                <div>
                  <Label>Giá so sánh</Label>
                  <Input
                    type="number"
                    min={1000}
                    value={editingVariant.compareAtPriceCents ?? ''}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        compareAtPriceCents: e.target.value
                          ? Number(e.target.value)
                          : null,
                      })
                    }
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Mã màu</Label>
                  <Input
                    type="color"
                    value={editingVariant.colorHex}
                    onChange={(e) =>
                      setEditingVariant({
                        ...editingVariant,
                        colorHex: e.target.value,
                      })
                    }
                    className="mt-1 h-10"
                  />
                </div>
              </div>
              <div className="mt-4 flex justify-end gap-2">
                <Button
                  type="button"
                  variant="outline"
                  onClick={() => setEditingVariant(null)}
                >
                  Hủy
                </Button>
                <Button type="submit" disabled={saving}>
                  Lưu phiên bản
                </Button>
              </div>
            </form>
          ) : null}

          {canManage ? (
            <form
              onSubmit={addVariant}
              className="rounded-2xl bg-card p-6 shadow-sm"
            >
              <h3 className="flex items-center gap-2 font-heading text-xl font-semibold">
                <Plus className="size-4 text-accent" /> Bổ sung màu / kích thước
                mới
              </h3>
              <div className="mt-4 grid gap-4 sm:grid-cols-4">
                <div>
                  <Label>SKU *</Label>
                  <Input
                    required
                    value={newSku}
                    onChange={(e) => setNewSku(e.target.value)}
                    placeholder="NET-SKU-M"
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Màu sắc *</Label>
                  <Input
                    required
                    value={newColor}
                    onChange={(e) => setNewColor(e.target.value)}
                    placeholder="Trắng ngà"
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Mã màu *</Label>
                  <Input
                    type="color"
                    value={newColorHex}
                    onChange={(e) => setNewColorHex(e.target.value)}
                    className="mt-1 h-10"
                  />
                </div>
                <div>
                  <Label>Kích thước *</Label>
                  <Input
                    required
                    value={newSize}
                    onChange={(e) => setNewSize(e.target.value)}
                    placeholder="M / 40 / One size"
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Giá bán (VND) *</Label>
                  <Input
                    type="number"
                    min={1000}
                    required
                    value={newPrice}
                    onChange={(e) => setNewPrice(e.target.value)}
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Giá so sánh</Label>
                  <Input
                    type="number"
                    min={1000}
                    value={newCompareAt}
                    onChange={(e) => setNewCompareAt(e.target.value)}
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Kho mở tồn</Label>
                  <select
                    value={newWarehouseId}
                    onChange={(e) => setNewWarehouseId(e.target.value)}
                    className="mt-1 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                  >
                    {product.options.warehouses.map((w) => (
                      <option key={w.id} value={w.id}>
                        {w.code} · {w.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <Label>Tồn đầu</Label>
                  <Input
                    type="number"
                    min={0}
                    value={newOpeningStock}
                    onChange={(e) => setNewOpeningStock(e.target.value)}
                    className="mt-1"
                  />
                </div>
              </div>
              <Button
                type="submit"
                disabled={saving}
                className="mt-4 rounded-full"
              >
                <Plus className="size-4" /> Thêm phiên bản
              </Button>
            </form>
          ) : null}
        </div>
      ) : null}

      {tab === 'media' ? (
        <div className="space-y-6">
          <section className="rounded-2xl bg-card p-6 shadow-sm">
            <h2 className="font-heading text-2xl font-semibold">
              Thư viện hình ảnh ({mediaList.length})
            </h2>
            <div className="mt-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
              {mediaList.map((m, idx) => (
                <article
                  key={m.id}
                  className="overflow-hidden rounded-xl border border-border bg-background p-3"
                >
                  <div className="relative aspect-[4/3] overflow-hidden rounded-lg bg-secondary">
                    <Image
                      src={m.url}
                      alt={m.altText}
                      fill
                      unoptimized
                      sizes="(max-width: 768px) 100vw, 33vw"
                      className="object-cover"
                    />
                  </div>
                  <div className="mt-3 space-y-2 text-xs">
                    <div className="flex flex-wrap items-center gap-1.5">
                      {m.isPrimary ? (
                        <Badge className="bg-accent text-accent-foreground">
                          <Star className="mr-1 size-3 fill-current" /> Ảnh đại
                          diện
                        </Badge>
                      ) : null}
                      {m.color ? (
                        <Badge variant="outline">Màu: {m.color}</Badge>
                      ) : null}
                    </div>
                    <p className="truncate font-medium">{m.altText}</p>
                    {canManage ? (
                      <div className="flex flex-wrap gap-1.5 pt-1">
                        {!m.isPrimary ? (
                          <Button
                            size="sm"
                            variant="outline"
                            onClick={() => void setPrimaryMedia(m.id)}
                          >
                            Đặt đại diện
                          </Button>
                        ) : null}
                        <Button
                          size="sm"
                          variant="outline"
                          disabled={idx === 0}
                          onClick={() => void moveMedia(idx, -1)}
                          aria-label="Lên trước"
                        >
                          <ArrowUp className="size-3.5" />
                        </Button>
                        <Button
                          size="sm"
                          variant="outline"
                          disabled={idx === mediaList.length - 1}
                          onClick={() => void moveMedia(idx, 1)}
                          aria-label="Ra sau"
                        >
                          <ArrowDown className="size-3.5" />
                        </Button>
                        <Button
                          size="sm"
                          variant="ghost"
                          onClick={() => void deleteMedia(m.id)}
                          aria-label="Gỡ ảnh"
                        >
                          <Trash2 className="size-3.5 text-destructive" />
                        </Button>
                      </div>
                    ) : null}
                  </div>
                </article>
              ))}
            </div>
          </section>

          {canManage ? (
            <form
              onSubmit={uploadMedia}
              className="rounded-2xl bg-card p-6 shadow-sm"
            >
              <h3 className="flex items-center gap-2 font-heading text-xl font-semibold">
                <ImagePlus className="size-4 text-accent" /> Tải lên ảnh mới
              </h3>
              <div className="mt-4 grid gap-4 sm:grid-cols-3">
                <div>
                  <Label>Chọn tệp ảnh *</Label>
                  <Input
                    type="file"
                    required
                    accept="image/jpeg,image/png,image/webp,image/avif"
                    onChange={(e) =>
                      setMediaFile(e.target.files?.[0] ?? null)
                    }
                    className="mt-1 h-10"
                  />
                </div>
                <div>
                  <Label>Mô tả ảnh (Alt text)</Label>
                  <Input
                    value={mediaAlt}
                    onChange={(e) => setMediaAlt(e.target.value)}
                    placeholder="Góc chụp mặt trước / chất liệu…"
                    className="mt-1"
                  />
                </div>
                <div>
                  <Label>Gắn theo màu (tùy chọn)</Label>
                  <select
                    value={mediaColor}
                    onChange={(e) => setMediaColor(e.target.value)}
                    className="mt-1 h-10 w-full rounded-md border border-input bg-background px-3 text-sm"
                  >
                    <option value="">Dùng chung tất cả màu</option>
                    {uniqueColors.map((c) => (
                      <option key={c} value={c}>
                        {c}
                      </option>
                    ))}
                  </select>
                </div>
              </div>
              <label className="mt-3 flex items-center gap-2 text-xs">
                <input
                  type="checkbox"
                  checked={mediaPrimary}
                  onChange={(e) => setMediaPrimary(e.target.checked)}
                />
                Đặt làm ảnh đại diện chính
              </label>
              <Button
                type="submit"
                disabled={saving || !mediaFile}
                className="mt-4 rounded-full"
              >
                {saving ? (
                  <LoaderCircle className="size-4 animate-spin" />
                ) : (
                  <ImagePlus className="size-4" />
                )}
                Tải lên & Thêm vào thư viện
              </Button>
            </form>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
