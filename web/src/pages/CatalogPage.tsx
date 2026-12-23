import { type FormEvent, useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { ApiError, toUserErrorMessage } from '../api/errors';
import type { CopyItem, CopyStatus, Page, TitleInput, TitleSummary } from '../api/types';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { StatusBanner, type StatusMessage } from '../components/StatusBanner';
import { copyStatusLabel } from '../lib/format';
import {
  normalizeTagOrNull,
  splitSemicolonList,
  validateCopyInput,
  validateTitleInput
} from '../lib/validation';

const PAGE_SIZE = 50;

export default function CatalogPage() {
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [titles, setTitles] = useState<Page<TitleSummary> | null>(null);
  const [selectedTitleId, setSelectedTitleId] = useState<string | null>(null);
  const [titleStatus, setTitleStatus] = useState<StatusMessage | null>(null);
  const [titleBusy, setTitleBusy] = useState(false);

  const [copies, setCopies] = useState<CopyItem[]>([]);
  const [selectedCopyId, setSelectedCopyId] = useState<string | null>(null);
  const [copyStatus, setCopyStatus] = useState<StatusMessage | null>(null);
  const [copyBusy, setCopyBusy] = useState(false);

  const [confirmState, setConfirmState] = useState<ConfirmState | null>(null);

  // Title modal
  const titleDialogRef = useRef<HTMLDialogElement>(null);
  const [titleModalMode, setTitleModalMode] = useState<'create' | 'edit' | null>(null);
  const [tIsbn, setTIsbn] = useState('');
  const [tTitle, setTTitle] = useState('');
  const [tAuthors, setTAuthors] = useState('');
  const [tSubjects, setTSubjects] = useState('');
  const [tCoverUrl, setTCoverUrl] = useState('');
  const [titleModalErr, setTitleModalErr] = useState<string | null>(null);

  // Copy modal
  const copyDialogRef = useRef<HTMLDialogElement>(null);
  const [copyModalMode, setCopyModalMode] = useState<'create' | 'edit' | null>(null);
  const [cBarcode, setCBarcode] = useState('');
  const [cTagId, setCTagId] = useState('');
  const [cShelf, setCShelf] = useState('');
  const [cStatus, setCStatus] = useState<CopyStatus>('LENDABLE');
  const [copyModalErr, setCopyModalErr] = useState<string | null>(null);

  const loadTitles = useCallback(async (q: string, p: number, keepTitleId?: string | null) => {
    setTitleBusy(true);
    try {
      const res = await api.searchTitles(q, p, PAGE_SIZE);
      setTitles(res);
      if (keepTitleId && res.items.some((t) => t.titleId === keepTitleId)) {
        setSelectedTitleId(keepTitleId);
      } else if (!res.items.some((t) => t.titleId === selectedTitleId)) {
        setSelectedTitleId(res.items[0]?.titleId ?? null);
      }
      setTitleStatus({
        kind: res.items.length === 0 ? 'info' : 'ok',
        text: res.items.length === 0 ? 'Không tìm thấy đầu sách nào.' : `${res.total} đầu sách.`
      });
    } catch (err) {
      setTitleStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setTitleBusy(false);
    }
  }, [selectedTitleId]);

  const loadCopies = useCallback(async (titleId: string | null) => {
    if (!titleId) {
      setCopies([]);
      setSelectedCopyId(null);
      return;
    }
    setCopyBusy(true);
    try {
      const items = await api.titleCopies(titleId);
      setCopies(items);
      setSelectedCopyId((prev) => (prev && items.some((c) => c.copyId === prev) ? prev : null));
    } catch (err) {
      setCopyStatus({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setCopyBusy(false);
    }
  }, []);

  useEffect(() => {
    void loadTitles('', 0);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    void loadCopies(selectedTitleId);
  }, [selectedTitleId, loadCopies]);

  useEffect(() => {
    const dialog = titleDialogRef.current;
    if (!dialog) return;
    if (titleModalMode && !dialog.open) dialog.showModal();
    else if (!titleModalMode && dialog.open) dialog.close();
  }, [titleModalMode]);

  useEffect(() => {
    const dialog = copyDialogRef.current;
    if (!dialog) return;
    if (copyModalMode && !dialog.open) dialog.showModal();
    else if (!copyModalMode && dialog.open) dialog.close();
  }, [copyModalMode]);

  const selectedTitle = titles?.items.find((t) => t.titleId === selectedTitleId) ?? null;
  const selectedCopy = copies.find((c) => c.copyId === selectedCopyId) ?? null;

  function openAddTitle() {
    setTIsbn('');
    setTTitle('');
    setTAuthors('');
    setTSubjects('');
    setTCoverUrl('');
    setTitleModalErr(null);
    setTitleModalMode('create');
  }

  function openEditTitle(t: TitleSummary) {
    setTIsbn(t.isbn);
    setTTitle(t.title);
    setTAuthors(t.authors.join('; '));
    setTSubjects(t.subjects.join('; '));
    setTCoverUrl(t.coverUrl ?? '');
    setTitleModalErr(null);
    setTitleModalMode('edit');
  }

  async function handleTitleSubmit(e: FormEvent) {
    e.preventDefault();
    const input: TitleInput = {
      isbn: tIsbn.trim(),
      title: tTitle.trim(),
      authors: splitSemicolonList(tAuthors),
      subjects: splitSemicolonList(tSubjects),
      coverUrl: tCoverUrl.trim() ? tCoverUrl.trim() : null
    };
    const probs = validateTitleInput(input);
    if (probs.length > 0) {
      setTitleModalErr(probs.join(' '));
      return;
    }
    setTitleBusy(true);
    setTitleModalErr(null);
    try {
      if (titleModalMode === 'create') {
        const created = await api.createTitle(input);
        setTitleModalMode(null);
        setTitleStatus({ kind: 'ok', text: `Đã thêm đầu sách ${created.title}.` });
        await loadTitles(query, page, created.titleId);
      } else if (selectedTitle) {
        const saved = await api.updateTitle(selectedTitle.titleId, input);
        setTitleModalMode(null);
        setTitleStatus({ kind: 'ok', text: `Đã cập nhật đầu sách ${saved.title}.` });
        await loadTitles(query, page, saved.titleId);
      }
    } catch (err) {
      setTitleModalErr(toUserErrorMessage(err));
    } finally {
      setTitleBusy(false);
    }
  }

  function handleDeleteTitle(t: TitleSummary) {
    setConfirmState({
      title: 'Xóa đầu sách',
      body: `Xóa đầu sách "${t.title}"? Thao tác này không thể hoàn tác.`,
      confirmLabel: 'Xóa đầu sách',
      danger: true,
      onConfirm: async () => {
        setTitleBusy(true);
        try {
          await api.deleteTitle(t.titleId);
          setTitleStatus({ kind: 'ok', text: `Đã xóa đầu sách ${t.title}.` });
          await loadTitles(query, page, null);
        } catch (err) {
          if (err instanceof ApiError && err.code === 'CONFLICT') {
            setTitleStatus({ kind: 'error', text: 'Không xóa được: đầu sách còn bản sao hoặc đặt trước.' });
          } else {
            setTitleStatus({ kind: 'error', text: toUserErrorMessage(err) });
          }
          setTitleBusy(false);
        }
      }
    });
  }

  function openAddCopy() {
    setCBarcode('');
    setCTagId('');
    setCShelf('');
    setCStatus('LENDABLE');
    setCopyModalErr(null);
    setCopyModalMode('create');
  }

  function openEditCopy(c: CopyItem) {
    setCBarcode(c.barcode);
    setCTagId(c.tagId ?? '');
    setCShelf(c.shelf ?? '');
    setCStatus(c.status);
    setCopyModalErr(null);
    setCopyModalMode('edit');
  }

  async function handleCopySubmit(e: FormEvent) {
    e.preventDefault();
    if (!selectedTitle) return;
    const editing = copyModalMode === 'edit';
    const payload = {
      barcode: cBarcode.trim(),
      tagId: normalizeTagOrNull(cTagId),
      shelf: cShelf.trim() ? cShelf.trim() : null,
      status: cStatus
    };
    const probs = validateCopyInput(payload, editing);
    if (probs.length > 0) {
      setCopyModalErr(probs.join(' '));
      return;
    }
    setCopyBusy(true);
    setCopyModalErr(null);
    try {
      if (!editing) {
        const created = await api.createCopy(selectedTitle.titleId, payload);
        setCopyModalMode(null);
        setCopyStatus({ kind: 'ok', text: `Đã thêm bản sao ${created.barcode}.` });
      } else if (selectedCopy) {
        const saved = await api.updateCopy(selectedCopy.copyId, payload);
        setCopyModalMode(null);
        setCopyStatus({ kind: 'ok', text: `Đã cập nhật bản sao ${saved.barcode}.` });
      }
      await Promise.all([loadCopies(selectedTitle.titleId), loadTitles(query, page, selectedTitle.titleId)]);
    } catch (err) {
      setCopyModalErr(toUserErrorMessage(err));
    } finally {
      setCopyBusy(false);
    }
  }

  const totalPages = titles ? Math.max(1, Math.ceil(titles.total / PAGE_SIZE)) : 1;

  return (
    <div className="split-grid">
      <section className="panel stack-md">
        <h1 className="page-title">Danh mục sách</h1>

        <form
          className="row"
          onSubmit={(e) => {
            e.preventDefault();
            setPage(0);
            void loadTitles(query, 0);
          }}
        >
          <input
            type="search"
            aria-label="Tìm đầu sách"
            className="input grow"
            placeholder="Tên sách, tác giả, ISBN hoặc chủ đề"
            value={query}
            disabled={titleBusy}
            onChange={(e) => setQuery(e.target.value)}
          />
          <button type="submit" className="btn btn-primary" disabled={titleBusy}>
            Tìm
          </button>
        </form>

        <div className="row">
          <button type="button" className="btn btn-primary" disabled={titleBusy} onClick={openAddTitle}>
            Thêm đầu sách
          </button>
          <button
            type="button"
            className="btn"
            disabled={titleBusy || !selectedTitle}
            onClick={() => selectedTitle && openEditTitle(selectedTitle)}
          >
            Sửa đầu sách
          </button>
          <button
            type="button"
            className="btn btn-danger"
            disabled={titleBusy || !selectedTitle}
            onClick={() => selectedTitle && handleDeleteTitle(selectedTitle)}
          >
            Xóa đầu sách
          </button>
        </div>

        <StatusBanner status={titleStatus} />

        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Bìa</th>
                <th>Tên sách</th>
                <th>Tác giả</th>
                <th>ISBN</th>
                <th className="cell-num">Còn sẵn</th>
              </tr>
            </thead>
            <tbody>
              {!titles || titles.items.length === 0 ? (
                <tr>
                  <td colSpan={5} className="muted">
                    Chưa có kết quả.
                  </td>
                </tr>
              ) : (
                titles.items.map((t) => (
                  <tr
                    key={t.titleId}
                    className={`clickable ${selectedTitleId === t.titleId ? 'selected' : ''}`}
                    onClick={() => setSelectedTitleId(t.titleId)}
                  >
                    <td>
                      {t.coverUrl && t.coverUrl.startsWith('https://') ? (
                        <img
                          src={t.coverUrl}
                          alt=""
                          className="cover-thumb"
                          loading="lazy"
                          referrerPolicy="no-referrer"
                        />
                      ) : (
                        <span className="muted">—</span>
                      )}
                    </td>
                    <td>{t.title}</td>
                    <td>{t.authors.join(', ')}</td>
                    <td className="mono">{t.isbn}</td>
                    <td className="cell-num">{t.copiesAvailable}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>

        {titles ? (
          <div className="row-between">
            <span className="muted tabular">
              Trang {page + 1}/{totalPages} · {titles.total} đầu sách
            </span>
            <div className="row">
              <button
                type="button"
                className="btn btn-sm"
                disabled={titleBusy || page <= 0}
                onClick={() => {
                  const next = page - 1;
                  setPage(next);
                  void loadTitles(query, next);
                }}
              >
                Trang trước
              </button>
              <button
                type="button"
                className="btn btn-sm"
                disabled={titleBusy || page + 1 >= totalPages}
                onClick={() => {
                  const next = page + 1;
                  setPage(next);
                  void loadTitles(query, next);
                }}
              >
                Trang sau
              </button>
            </div>
          </div>
        ) : null}
      </section>

      <section className="panel stack-md">
        <h2 className="section-title">
          {selectedTitle ? `Bản sao của: ${selectedTitle.title}` : 'Bản sao'}
        </h2>
        <div className="hardware-note">
          Đọc/ghi tag NFC bằng đầu đọc phần cứng chỉ có trên ứng dụng desktop (desktop app only). Trên web vẫn có thể nhập hoặc quét mã tag 14 hoặc 16 ký tự hex.
        </div>

        <div className="row">
          <button type="button" className="btn btn-primary" disabled={copyBusy || !selectedTitle} onClick={openAddCopy}>
            Thêm bản sao
          </button>
          <button
            type="button"
            className="btn"
            disabled={copyBusy || !selectedCopy}
            onClick={() => selectedCopy && openEditCopy(selectedCopy)}
          >
            Sửa bản sao
          </button>
        </div>

        <StatusBanner status={copyStatus} />

        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Mã vạch</th>
                <th>Tag NFC</th>
                <th>Kệ</th>
                <th>Trạng thái</th>
                <th>Mượn</th>
              </tr>
            </thead>
            <tbody>
              {!selectedTitle ? (
                <tr>
                  <td colSpan={5} className="muted">
                    Chọn một đầu sách để xem bản sao.
                  </td>
                </tr>
              ) : copies.length === 0 ? (
                <tr>
                  <td colSpan={5} className="muted">
                    Đầu sách này chưa có bản sao.
                  </td>
                </tr>
              ) : (
                copies.map((c) => (
                  <tr
                    key={c.copyId}
                    className={`clickable ${selectedCopyId === c.copyId ? 'selected' : ''}`}
                    onClick={() => setSelectedCopyId(c.copyId)}
                  >
                    <td className="mono">{c.barcode}</td>
                    <td className="mono">{c.tagId ?? '(chưa gắn)'}</td>
                    <td>{c.shelf ?? ''}</td>
                    <td>{copyStatusLabel(c.status)}</td>
                    <td>{c.onLoan ? <span className="badge badge-warn">Đang mượn</span> : ''}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>

      <dialog
        ref={titleDialogRef}
        className="dialog"
        onCancel={(e) => {
          e.preventDefault();
          if (!titleBusy) setTitleModalMode(null);
        }}
      >
        <form className="dialog-body stack-md" onSubmit={handleTitleSubmit}>
          <h2 className="dialog-title">{titleModalMode === 'create' ? 'Thêm đầu sách' : 'Sửa đầu sách'}</h2>
          <div className="field">
            <label className="field-label" htmlFor="t-isbn">
              ISBN
            </label>
            <input id="t-isbn" type="text" className="input mono" value={tIsbn} onChange={(e) => setTIsbn(e.target.value)} />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="t-title">
              Tên sách
            </label>
            <input id="t-title" type="text" className="input" value={tTitle} onChange={(e) => setTTitle(e.target.value)} />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="t-authors">
              Tác giả (cách nhau bằng ;)
            </label>
            <input
              id="t-authors"
              type="text"
              className="input"
              value={tAuthors}
              onChange={(e) => setTAuthors(e.target.value)}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="t-subjects">
              Chủ đề (cách nhau bằng ;)
            </label>
            <input
              id="t-subjects"
              type="text"
              className="input"
              value={tSubjects}
              onChange={(e) => setTSubjects(e.target.value)}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="t-cover">
              Ảnh bìa (https://, tùy chọn)
            </label>
            <input
              id="t-cover"
              type="url"
              className="input"
              placeholder="https://..."
              value={tCoverUrl}
              onChange={(e) => setTCoverUrl(e.target.value)}
            />
          </div>

          {titleModalErr ? (
            <div className="banner banner-error" role="alert">
              {titleModalErr}
            </div>
          ) : null}

          <div className="dialog-actions">
            <button type="button" className="btn" disabled={titleBusy} onClick={() => setTitleModalMode(null)}>
              Hủy
            </button>
            <button type="submit" className="btn btn-primary" disabled={titleBusy} aria-busy={titleBusy}>
              {titleBusy ? 'Đang lưu…' : 'Lưu'}
            </button>
          </div>
        </form>
      </dialog>

      <dialog
        ref={copyDialogRef}
        className="dialog"
        onCancel={(e) => {
          e.preventDefault();
          if (!copyBusy) setCopyModalMode(null);
        }}
      >
        <form className="dialog-body stack-md" onSubmit={handleCopySubmit}>
          <h2 className="dialog-title">{copyModalMode === 'create' ? 'Thêm bản sao' : 'Sửa bản sao'}</h2>
          <div className="field">
            <label className="field-label" htmlFor="c-barcode">
              Mã vạch
            </label>
            <input
              id="c-barcode"
              type="text"
              className="input mono"
              value={cBarcode}
              onChange={(e) => setCBarcode(e.target.value)}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="c-tag">
              Tag NFC (14 hoặc 16 hex, để trống nếu chưa gắn)
            </label>
            <input
              id="c-tag"
              type="text"
              maxLength={16}
              className="input mono"
              value={cTagId}
              onChange={(e) => setCTagId(e.target.value)}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="c-shelf">
              Kệ (tùy chọn)
            </label>
            <input id="c-shelf" type="text" className="input" value={cShelf} onChange={(e) => setCShelf(e.target.value)} />
          </div>
          {copyModalMode === 'edit' ? (
            <div className="field">
              <label className="field-label" htmlFor="c-status">
                Trạng thái
              </label>
              <select
                id="c-status"
                className="select"
                value={cStatus}
                onChange={(e) => setCStatus(e.target.value as CopyStatus)}
              >
                <option value="LENDABLE">Cho mượn</option>
                <option value="WITHDRAWN">Đã rút khỏi kho</option>
                <option value="LOST">Mất</option>
              </select>
            </div>
          ) : null}

          {copyModalErr ? (
            <div className="banner banner-error" role="alert">
              {copyModalErr}
            </div>
          ) : null}

          <div className="dialog-actions">
            <button type="button" className="btn" disabled={copyBusy} onClick={() => setCopyModalMode(null)}>
              Hủy
            </button>
            <button type="submit" className="btn btn-primary" disabled={copyBusy} aria-busy={copyBusy}>
              {copyBusy ? 'Đang lưu…' : 'Lưu'}
            </button>
          </div>
        </form>
      </dialog>

      <ConfirmDialog request={confirmState} busy={titleBusy} onClose={() => setConfirmState(null)} />
    </div>
  );
}
