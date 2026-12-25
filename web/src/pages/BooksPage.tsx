import { type FormEvent, useState } from 'react';
import { api } from '../api/client';
import { ApiError, toUserErrorMessage } from '../api/errors';
import type { CopyFound, CopyItem, CopyStatus, DeskTitle, TitleDetail, TitleInput } from '../api/types';
import { ConfirmDialog, type ConfirmState } from '../components/ConfirmDialog';
import { Modal } from '../components/Modal';
import { ProblemsModal } from '../components/ProblemsModal';
import { LoadError, ResultList, SearchBar, useSearch } from '../components/SearchBar';
import { DataTable, ListPanel, SplitView } from '../components/SplitView';
import { TicketListPanel } from '../components/TicketListPanel';
import { BookCover } from '../components/BookCover';
import { copyStateLabel, copyStatusLabel, formatVnd, isFreeCopy, parseVnd } from '../lib/format';
import { openNewTicket, whyNoFreeCopy } from '../lib/transfer';
import { useEntryQuery } from '../lib/useEntryQuery';
import { notify } from '../lib/toast';
import { refreshAll, useLive } from '../lib/useLive';
import { normalizeTagOrNull, splitSemicolonList, validateCopyInput, validateTitleInput } from '../lib/validation';
import { bookLists, type BookList } from '../lib/views';

const LISTS: { key: BookList; label: string }[] = [
  { key: 'copies', label: 'Bản sao' },
  { key: 'loans', label: 'Đang mượn' },
  { key: 'reservations', label: 'Đặt trước' }
];

const MATCH_HINT = { COPY: 'khớp bản sao', TICKET: 'khớp phiếu', MEMBER: 'khớp người mượn', TITLE: null };

interface Selection {
  id: string;
  lists: BookList[];
  copyId: string | null;
  ticketId: string | null;
}

const plain = (id: string): Selection => ({ id, lists: bookLists(null), copyId: null, ticketId: null });

export default function BooksPage() {
  const entry = useEntryQuery().get('titleId');
  const [selected, setSelected] = useState<Selection | null>(entry ? plain(entry) : null);
  const [creating, setCreating] = useState(false);

  function choose(t: DeskTitle) {
    notify(null);
    setSelected({ id: t.titleId, lists: bookLists(t.matchedBy), copyId: t.matchedCopyId, ticketId: t.matchedTicketId });
  }
  const search = useSearch((q, page, size) => api.searchDeskTitles(q, page, size), choose);

  return (
    <div className="stack-md">
      <h1 className="page-title">Sách</h1>
      <SearchBar
        label="Tìm sách"
        placeholder="Tên sách, tác giả, ISBN, mã vạch, tag, kệ, mã phiếu hoặc người mượn"
        createLabel="Thêm đầu sách"
        onSearch={search.submit}
        onCreate={() => setCreating(true)}
      />
      <ResultList
        search={search}
        noun="đầu sách"
        itemKey={(t) => t.titleId}
        selectedKey={selected?.id ?? null}
        onChoose={choose}
        render={(t) => (
          <>
            <BookCover url={t.coverUrl} />
            <strong>{t.title}</strong>
            <span className="muted">
              {t.authors.join(', ')} · <span className="mono">{t.isbn}</span>
            </span>
            <span className="badges">
              <span className={`badge ${t.copiesAvailable > 0 ? 'badge-ok' : 'badge-neutral'}`}>
                còn {t.copiesAvailable}/{t.copiesTotal}
              </span>
              {t.matchedBy && MATCH_HINT[t.matchedBy] ? <span className="badge badge-warn">{MATCH_HINT[t.matchedBy]}</span> : null}
            </span>
          </>
        )}
      />

      {selected ? (
        <TitleView
          key={`${selected.id}|${selected.copyId}|${selected.ticketId}|${selected.lists.join()}`}
          selection={selected}
          onDeleted={(name) => {
            setSelected(null);
            notify({ kind: 'ok', text: `Đã xóa đầu sách ${name}.` });
          }}
        />
      ) : null}

      {creating ? (
        <TitleForm
          onClose={() => setCreating(false)}
          onSaved={(saved) => {
            notify({ kind: 'ok', text: `Đã thêm đầu sách ${saved.title}.` });
            setSelected(plain(saved.titleId));
          }}
        />
      ) : null}
    </div>
  );
}

function TitleView({ selection, onDeleted }: { selection: Selection; onDeleted: (title: string) => void }) {
  const { id, lists, copyId, ticketId } = selection;
  const detail = useLive(`title|${id}`, () => api.titleDetail(id));
  const policy = useLive('policy', () => api.policy());
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [editing, setEditing] = useState(false);
  const [problems, setProblems] = useState<string[] | null>(null);
  const [busy, setBusy] = useState(false);

  /** From one copy, or from the title when the desk has yet to choose which copy. */
  async function newTicket(copy?: CopyItem) {
    setBusy(true);
    try {
      let one = copy?.copyId;
      if (!one) {
        const copies = await api.titleCopies(id);
        const free = copies.filter(isFreeCopy);
        if (free.length === 0) {
          setProblems(await whyNoFreeCopy(id, copies));
          return;
        }
        if (free.length === 1) one = free[0]?.copyId;
      }
      setProblems(await openNewTicket(one ? { titleId: id, copyId: one } : { titleId: id }));
    } catch (err) {
      notify({ kind: 'error', text: toUserErrorMessage(err) });
    } finally {
      setBusy(false);
    }
  }

  const title = detail.data;
  if (!title) {
    return detail.error ? <LoadError message={detail.error} onRetry={detail.reload} /> : <p className="muted">Đang tải sách…</p>;
  }

  function remove(t: TitleDetail) {
    setConfirm({
      title: 'Xóa đầu sách',
      body: `Xóa đầu sách "${t.title}"? Thao tác này không thể hoàn tác.`,
      confirmLabel: 'Xóa đầu sách',
      danger: true,
      onConfirm: async () => {
        setBusy(true);
        try {
          await api.deleteTitle(id);
          onDeleted(t.title);
          refreshAll();
        } catch (err) {
          const inUse = err instanceof ApiError && err.code === 'CONFLICT';
          notify({
            kind: 'error',
            text: inUse ? 'Không xóa được: đầu sách còn bản sao hoặc đặt trước.' : toUserErrorMessage(err)
          });
          setBusy(false);
        }
      }
    });
  }

  const info = (
    <>
      <BookCover url={title.coverUrl} large />
      <h2 className="section-title">{title.title}</h2>
      {detail.error ? <LoadError message={detail.error} onRetry={detail.reload} /> : null}
      <dl className="kv-grid">
        <dt>Tác giả</dt>
        <dd>{title.authors.join(', ')}</dd>
        <dt>Chủ đề</dt>
        <dd>{title.subjects.join(', ') || '—'}</dd>
        <dt>ISBN</dt>
        <dd className="mono">{title.isbn}</dd>
        <dt>Còn sẵn</dt>
        <dd className="tabular">
          {title.copiesAvailable}/{title.copiesTotal} bản
        </dd>
        <dt>Giá đền sách</dt>
        <dd className="tabular">
          {title.replacementPriceVnd !== null
            ? formatVnd(title.replacementPriceVnd)
            : `Mặc định${policy.data ? ` (${formatVnd(policy.data.replacementDefaultVnd)})` : ''}`}
        </dd>
      </dl>
      <div className="row">
        <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void newTicket()}>
          Tạo phiếu mượn
        </button>
        <button type="button" className="btn" disabled={busy} onClick={() => setEditing(true)}>
          Sửa đầu sách
        </button>
        <button type="button" className="btn btn-danger" disabled={busy} onClick={() => remove(title)}>
          Xóa đầu sách
        </button>
      </div>
    </>
  );

  return (
    <>
      <SplitView
        info={info}
        lists={LISTS}
        initial={lists}
        render={(list) => {
          switch (list) {
            case 'copies':
              return <CopiesPanel titleId={id} highlightId={copyId} busy={busy} onTicket={(c) => void newTicket(c)} />;
            case 'loans':
              return (
                <TicketListPanel
                  title="Đang mượn"
                  of={{ titleId: id }}
                  statuses={['BORROWED']}
                  highlightId={ticketId}
                  empty="Không ai đang mượn."
                />
              );
            case 'reservations':
              return (
                <TicketListPanel
                  title="Đặt trước"
                  of={{ titleId: id }}
                  statuses={['READY', 'WAITING']}
                  highlightId={ticketId}
                  empty="Không có đặt trước."
                />
              );
          }
        }}
      />
      {editing ? (
        <TitleForm
          title={title}
          onClose={() => setEditing(false)}
          onSaved={(saved) => notify({ kind: 'ok', text: `Đã cập nhật đầu sách ${saved.title}.` })}
        />
      ) : null}
      {problems ? <ProblemsModal problems={problems} onClose={() => setProblems(null)} /> : null}
      <ConfirmDialog request={confirm} busy={busy} onClose={() => setConfirm(null)} />
    </>
  );
}

interface CopiesPanelProps {
  titleId: string;
  highlightId: string | null;
  busy: boolean;
  onTicket: (copy: CopyItem) => void;
}

/** What "Đã tìm thấy" did to the lost-book charge. */
function foundMessage(res: CopyFound): string {
  const done = `Đã đưa bản ${res.copy.barcode} trở lại cho mượn.`;
  if (res.refundedVnd > 0) return `${done} Đã hoàn ${formatVnd(res.refundedVnd)} tiền đền vào số dư của bạn đọc.`;
  if (res.voidedVnd > 0) return `${done} Đã huỷ khoản đền chưa thu ${formatVnd(res.voidedVnd)}.`;
  return `${done} Không có khoản đền nào để huỷ hay hoàn tự động: nếu bạn đọc đã trả tiền đền, hãy hoàn tay.`;
}

function CopiesPanel({ titleId, highlightId, busy, onTicket }: CopiesPanelProps) {
  const live = useLive(`copies|${titleId}`, () => api.titleCopies(titleId));
  const [form, setForm] = useState<{ copy?: CopyItem } | null>(null);
  const [confirm, setConfirm] = useState<ConfirmState | null>(null);
  const [finding, setFinding] = useState(false);

  function found(c: CopyItem) {
    setConfirm({
      title: 'Đã tìm thấy sách',
      body: `Bản ${c.barcode} đã tìm thấy? Bản này cho mượn lại, khoản đền mất sách được huỷ hoặc hoàn vào số dư.`,
      confirmLabel: 'Đã tìm thấy',
      onConfirm: async () => {
        setFinding(true);
        try {
          notify({ kind: 'ok', text: foundMessage(await api.copyFound(c.copyId)) });
          refreshAll();
        } catch (err) {
          notify({ kind: 'error', text: toUserErrorMessage(err) });
        } finally {
          setFinding(false);
        }
      }
    });
  }

  return (
    <ListPanel title="Bản sao" live={live}>
      {(copies) => (
        <>
          <DataTable head={['Mã vạch', 'Tag NFC', 'Kệ', 'Tình trạng', 'Thao tác']} empty="Đầu sách này chưa có bản sao.">
            {copies.map((c) => (
              <tr key={c.copyId} className={c.copyId === highlightId ? 'highlight' : undefined}>
                <td className="mono">
                  {c.barcode}
                  {c.copyId === highlightId ? <span className="sr-only"> (khớp tìm kiếm)</span> : null}
                </td>
                <td className="mono">{c.tagId ?? '(chưa gắn)'}</td>
                <td>{c.shelf ?? ''}</td>
                <td>{copyStateLabel(c)}</td>
                <td>
                  <div className="row">
                    <button type="button" className="btn btn-sm" onClick={() => setForm({ copy: c })}>
                      Sửa
                    </button>
                    {isFreeCopy(c) ? (
                      <button type="button" className="btn btn-sm" disabled={busy} onClick={() => onTicket(c)}>
                        Tạo phiếu
                      </button>
                    ) : null}
                    {c.status === 'LOST' ? (
                      <button type="button" className="btn btn-sm" disabled={finding} onClick={() => found(c)}>
                        Đã tìm thấy
                      </button>
                    ) : null}
                  </div>
                </td>
              </tr>
            ))}
          </DataTable>
          <div>
            <button type="button" className="btn btn-sm" onClick={() => setForm({})}>
              Thêm bản sao
            </button>
          </div>
          {form ? (
            <CopyForm
              titleId={titleId}
              copy={form.copy}
              onClose={() => setForm(null)}
              onSaved={(text) => notify({ kind: 'ok', text })}
            />
          ) : null}
          <ConfirmDialog request={confirm} busy={finding} onClose={() => setConfirm(null)} />
        </>
      )}
    </ListPanel>
  );
}

interface CopyFormProps {
  titleId: string;
  copy?: CopyItem;
  onSaved: (message: string) => void;
  onClose: () => void;
}

function CopyForm({ titleId, copy, onSaved, onClose }: CopyFormProps) {
  const [barcode, setBarcode] = useState(copy?.barcode ?? '');
  const [tagId, setTagId] = useState(copy?.tagId ?? '');
  const [shelf, setShelf] = useState(copy?.shelf ?? '');
  const [status, setStatus] = useState<CopyStatus>(copy?.status ?? 'LENDABLE');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const payload = { barcode: barcode.trim(), tagId: normalizeTagOrNull(tagId), shelf: shelf.trim() || null, status };
    const problems = validateCopyInput(payload, copy !== undefined);
    if (problems.length > 0) {
      setError(problems.join(' '));
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const saved = copy ? await api.updateCopy(copy.copyId, payload) : await api.createCopy(titleId, payload);
      onSaved(`Đã ${copy ? 'cập nhật' : 'thêm'} bản sao ${saved.barcode}.`);
      onClose();
      refreshAll();
    } catch (err) {
      setError(toUserErrorMessage(err));
      setBusy(false);
    }
  }

  const field = (id: string, label: string, value: string, onChange: (v: string) => void, maxLength?: number) => (
    <div className="field">
      <label className="field-label" htmlFor={id}>
        {label}
      </label>
      <input
        id={id}
        className="input mono"
        autoComplete="off"
        maxLength={maxLength}
        value={value}
        onChange={(e) => onChange(e.target.value)}
      />
    </div>
  );

  return (
    <Modal title={copy ? 'Sửa bản sao' : 'Thêm bản sao'} busy={busy} onClose={onClose}>
      <form className="stack-md" onSubmit={handleSubmit}>
        {field('copy-barcode', 'Mã vạch', barcode, setBarcode)}
        {field('copy-tag', 'Tag NFC (14 hoặc 16 hex, để trống nếu chưa gắn)', tagId, setTagId, 16)}
        {field('copy-shelf', 'Kệ (tùy chọn)', shelf, setShelf)}
        {copy ? (
          <div className="field">
            <label className="field-label" htmlFor="copy-status">
              Trạng thái
            </label>
            <select id="copy-status" className="select" value={status} onChange={(e) => setStatus(e.target.value as CopyStatus)}>
              {(['LENDABLE', 'WITHDRAWN', 'LOST'] as const).map((s) => (
                <option key={s} value={s}>
                  {copyStatusLabel(s)}
                </option>
              ))}
            </select>
          </div>
        ) : null}
        {error ? (
          <div className="banner banner-error" role="alert">
            {error}
          </div>
        ) : null}
        <div className="dialog-actions">
          <button type="button" className="btn" disabled={busy} onClick={onClose}>
            Hủy
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
            Lưu
          </button>
        </div>
      </form>
    </Modal>
  );
}

interface TitleFormProps {
  title?: TitleDetail;
  onSaved: (title: TitleDetail) => void;
  onClose: () => void;
}

function TitleForm({ title, onSaved, onClose }: TitleFormProps) {
  const [isbn, setIsbn] = useState(title?.isbn ?? '');
  const [name, setName] = useState(title?.title ?? '');
  const [authors, setAuthors] = useState(title?.authors.join('; ') ?? '');
  const [subjects, setSubjects] = useState(title?.subjects.join('; ') ?? '');
  const [coverUrl, setCoverUrl] = useState(title?.coverUrl ?? '');
  const [price, setPrice] = useState(title?.replacementPriceVnd?.toString() ?? '');
  const policy = useLive('policy', () => api.policy());
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const input: TitleInput = {
      isbn: isbn.trim(),
      title: name.trim(),
      authors: splitSemicolonList(authors),
      subjects: splitSemicolonList(subjects),
      coverUrl: coverUrl.trim() || null,
      // Empty = the default price; text that is no amount fails the range check.
      replacementPriceVnd: price.trim() ? (parseVnd(price) ?? -1) : null
    };
    const problems = validateTitleInput(input);
    if (problems.length > 0) {
      setError(problems.join(' '));
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const saved = title ? await api.updateTitle(title.titleId, input) : await api.createTitle(input);
      onSaved(saved);
      onClose();
      refreshAll();
    } catch (err) {
      setError(toUserErrorMessage(err));
      setBusy(false);
    }
  }

  const field = (id: string, label: string, value: string, onChange: (v: string) => void, type = 'text') => (
    <div className="field">
      <label className="field-label" htmlFor={id}>
        {label}
      </label>
      <input id={id} type={type} className="input" autoComplete="off" value={value} onChange={(e) => onChange(e.target.value)} />
    </div>
  );

  return (
    <Modal title={title ? 'Sửa đầu sách' : 'Thêm đầu sách'} busy={busy} onClose={onClose}>
      <form className="stack-md" noValidate onSubmit={handleSubmit}>
        {field('title-isbn', 'ISBN', isbn, setIsbn)}
        {field('title-name', 'Tên sách', name, setName)}
        {field('title-authors', 'Tác giả (cách nhau bằng ;)', authors, setAuthors)}
        {field('title-subjects', 'Chủ đề (cách nhau bằng ;)', subjects, setSubjects)}
        {field('title-cover', 'Ảnh bìa (https://, tùy chọn)', coverUrl, setCoverUrl, 'url')}
        {field(
          'title-price',
          `Giá đền sách (VND, để trống = mặc định${policy.data ? ` ${formatVnd(policy.data.replacementDefaultVnd)}` : ''})`,
          price,
          setPrice
        )}
        {error ? (
          <div className="banner banner-error" role="alert">
            {error}
          </div>
        ) : null}
        <div className="dialog-actions">
          <button type="button" className="btn" disabled={busy} onClick={onClose}>
            Hủy
          </button>
          <button type="submit" className="btn btn-primary" disabled={busy} aria-busy={busy}>
            Lưu
          </button>
        </div>
      </form>
    </Modal>
  );
}
