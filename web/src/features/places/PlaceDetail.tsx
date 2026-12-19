// One place: both ratings, notes, whether you've been, and, once you have,
// each visit (with its photos) and what each of you said about it.
import { BackLink } from '../../components/BackLink';
import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent, type PointerEvent } from 'react';
import { api, errorMessage, type Place } from '../../api';
import { useCached } from '../../cache';
import { confirmDialog, Skeleton } from '../../components/Overlay';
import { StarPicker } from '../../components/Stars';
import { t, tn } from '../../i18n';
import { href, replaceRoute } from '../../router';
import { Avatar, personTone, useSpace } from '../../space';
import { categoryName, categoryOf, CategoryTile, Icon } from './categories';
import { Comments } from './Comments';
import { Visits } from './Visits';
import { mapLink, shortDate, today } from './format';
import { ErrorText } from '../../components/ErrorText';

export function PlaceDetail({ id }: { id: number }) {
  const { data: r, error: loadError, set: setR } = useCached(`place:${id}`, () => api.place(id), errorMessage);
  const [changeError, setError] = useState('');
  const error = changeError || loadError;
  const [busy, setBusy] = useState(false);
  // The date being picked for Mark as been, or null when closed.
  const [picking, setPicking] = useState<string | null>(null);
  const [repositioning, setRepositioning] = useState(false);
  const [coverMenu, setCoverMenu] = useState(false);
  const coverMenuBox = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState({ x: 50, y: 50 });
  const [dragging, setDragging] = useState(false);
  const coverImgRef = useRef<HTMLImageElement>(null);
  const dragStart = useRef<{ pointerId: number; clientX: number; clientY: number; startX: number; startY: number } | null>(null);
  const { space } = useSpace();

  useEffect(() => {
    if (!coverMenu) return;
    function onDown(e: globalThis.PointerEvent) {
      if (coverMenuBox.current && !coverMenuBox.current.contains(e.target as Node)) setCoverMenu(false);
    }
    function onKey(e: globalThis.KeyboardEvent) {
      if (e.key === 'Escape') setCoverMenu(false);
    }
    document.addEventListener('pointerdown', onDown);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', onDown);
      document.removeEventListener('keydown', onKey);
    };
  }, [coverMenu]);

  /** Runs a change that answers with the place as it now is. */
  async function change(fn: () => Promise<Place>) {
    setBusy(true);
    setError('');
    try {
      setR(await fn());
      return true;
    } catch (err) {
      setError(errorMessage(err));
      return false;
    } finally {
      setBusy(false);
    }
  }

  // Your stars change on the tap and are saved behind it; if that fails they
  // go back, and say why under them. Only the latest tap's answer counts.
  const [stars, setStars] = useState<number | null>(null);
  const [rateError, setRateError] = useState('');
  const rating = useRef(0);
  async function rate(n: number) {
    const mine = ++rating.current;
    setStars(n);
    setRateError('');
    try {
      const place = await api.rate(id, n);
      if (mine === rating.current) setR(place);
    } catch (err) {
      if (mine === rating.current) setRateError(errorMessage(err));
    } finally {
      if (mine === rating.current) setStars(null);
    }
  }

  async function saveBeen(e: FormEvent) {
    e.preventDefault();
    if (picking && (await change(() => api.setBeen(id, picking)))) setPicking(null);
  }

  async function remove() {
    if (!r) return;
    const yes = await confirmDialog({
      title: t('Delete {name}?', { name: r.name }),
      body: t('Its ratings go with it. This can’t be undone.'),
      confirm: t('Delete'),
      danger: true,
    });
    if (!yes) return;
    setBusy(true);
    try {
      await api.deletePlace(id);
      replaceRoute(r.visit_count > 0 ? 'home' : 'want');
    } catch (err) {
      setError(errorMessage(err));
      setBusy(false);
    }
  }

  if (!r) {
    return (
      <section className="stack">
        <BackLink href={href('home')} label="Our places" />
        {error ? (
          <ErrorText message={error} />
        ) : (
          <Skeleton rows={5} />
        )}
      </section>
    );
  }

  const mine = r.ratings.find((x) => x.me)?.stars ?? 0;
  const partner = space?.members.find((m) => !m.me);
  const theirs = r.ratings.find((x) => !x.me);
  const beenOn = r.last_visit;
  // The cover, big across the top: the original as it was taken, over its
  // thumbnail until it's in (an older server's place without cover_photo_id
  // shows just the thumbnail).
  const coverPhoto = (r.visits ?? []).flatMap((v) => v.photos ?? []).find((p) => p.id === r.cover_photo_id);
  const displayX = repositioning ? pos.x : (r.cover_x ?? 50);
  const displayY = repositioning ? pos.y : (r.cover_y ?? 50);
  const clampPct = (v: number) => Math.max(0, Math.min(100, v));

  function startReposition() {
    setPos({ x: r?.cover_x ?? 50, y: r?.cover_y ?? 50 });
    setRepositioning(true);
  }

  function onCoverPointerDown(e: PointerEvent<HTMLDivElement>) {
    if (!repositioning || busy) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    dragStart.current = { pointerId: e.pointerId, clientX: e.clientX, clientY: e.clientY, startX: pos.x, startY: pos.y };
    setDragging(true);
  }

  function onCoverPointerMove(e: PointerEvent<HTMLDivElement>) {
    const start = dragStart.current;
    if (!start || start.pointerId !== e.pointerId) return;
    const img = coverImgRef.current;
    const cw = e.currentTarget.clientWidth || 1;
    const ch = e.currentTarget.clientHeight || 1;
    const imgW = img?.naturalWidth || 0;
    const imgH = img?.naturalHeight || 0;
    let overflowX = cw;
    let overflowY = ch;
    if (imgW > 0 && imgH > 0) {
      const scale = Math.max(cw / imgW, ch / imgH);
      overflowX = imgW * scale - cw;
      overflowY = imgH * scale - ch;
    }
    const dx = e.clientX - start.clientX;
    const dy = e.clientY - start.clientY;
    // Dragging right (dx > 0) pulls left side into view => x decreases.
    // Dragging down (dy > 0) pulls top into view => y decreases.
    const nextX = overflowX > 1 ? clampPct(start.startX - (dx / overflowX) * 100) : start.startX;
    const nextY = overflowY > 1 ? clampPct(start.startY - (dy / overflowY) * 100) : start.startY;
    setPos({ x: nextX, y: nextY });
  }

  function onCoverPointerEnd(e: PointerEvent<HTMLDivElement>) {
    if (dragStart.current?.pointerId === e.pointerId) {
      dragStart.current = null;
      setDragging(false);
    }
  }

  function onCoverKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    if (!repositioning || busy) return;
    const step = e.shiftKey ? 1 : 5;
    if (e.key === 'ArrowLeft') {
      e.preventDefault();
      setPos((p) => ({ ...p, x: clampPct(p.x - step) }));
    } else if (e.key === 'ArrowRight') {
      e.preventDefault();
      setPos((p) => ({ ...p, x: clampPct(p.x + step) }));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setPos((p) => ({ ...p, y: clampPct(p.y - step) }));
    } else if (e.key === 'ArrowDown') {
      e.preventDefault();
      setPos((p) => ({ ...p, y: clampPct(p.y + step) }));
    }
  }

  async function saveReposition() {
    if (await change(() => api.setCoverPosition(id, Math.round(pos.x), Math.round(pos.y)))) {
      setRepositioning(false);
    }
  }

  return (
    <section className="stack">
      <div className="row spread place-bar">
        <BackLink href={href(beenOn ? 'home' : 'want')} label="Our places" />
        {r.cover && !repositioning && (
          <div className="cat-menu" ref={coverMenuBox}>
            <button
              type="button"
              className="icon-button"
              aria-haspopup="menu"
              aria-expanded={coverMenu}
              aria-label={t('More')}
              disabled={busy}
              onClick={() => setCoverMenu(!coverMenu)}
            >
              <Icon name="more" size={20} />
            </button>
            {coverMenu && (
              <div className="cat-menu-list end" role="menu" aria-label={t('More')}>
                <button
                  type="button"
                  role="menuitem"
                  disabled={busy}
                  onClick={() => {
                    setCoverMenu(false);
                    startReposition();
                  }}
                >
                  {t('Adjust cover')}
                </button>
              </div>
            )}
          </div>
        )}
      </div>
      {r.cover && (
        <>
          <div
            className={`place-cover-wrap${repositioning ? ' repositioning' : ''}${dragging ? ' dragging' : ''}`}
            tabIndex={repositioning ? 0 : undefined}
            role={repositioning ? 'application' : undefined}
            aria-label={repositioning ? t('Adjust cover') : undefined}
            onPointerDown={onCoverPointerDown}
            onPointerMove={onCoverPointerMove}
            onPointerUp={onCoverPointerEnd}
            onPointerCancel={onCoverPointerEnd}
            onKeyDown={onCoverKeyDown}
          >
            <img
              ref={coverImgRef}
              className="place-cover"
              src={coverPhoto?.url ?? r.cover}
              style={{
                backgroundImage: `url("${r.cover}")`,
                objectPosition: `${displayX}% ${displayY}%`,
                backgroundPosition: `${displayX}% ${displayY}%`,
              }}
              alt={t('Cover photo')}
              decoding="async"
              draggable={false}
            />
            {repositioning && <span className="cover-hint">{t('Drag to adjust')}</span>}
          </div>
          {repositioning && (
            <div className="cover-actions">
              <button type="button" disabled={busy} onClick={saveReposition}>
                {t('Save')}
              </button>
              <button type="button" className="secondary" disabled={busy} onClick={() => setRepositioning(false)}>
                {t('Cancel')}
              </button>
              <button
                type="button"
                className="link quiet"
                disabled={busy || (Math.round(pos.x) === 50 && Math.round(pos.y) === 50)}
                onClick={() => setPos({ x: 50, y: 50 })}
              >
                {t('Center')}
              </button>
            </div>
          )}
        </>
      )}
      <header className="stack tight">
        <h1 className="display">{r.name}</h1>
        <p className="lead place-kind">
          <CategoryTile category={categoryOf(r.category)} size="sm" />
          {[categoryName(categoryOf(r.category)), r.cuisine, r.area].filter(Boolean).join(' · ')}
        </p>
        {beenOn && (
          <p className="been-line">
            {r.visit_count > 1
              ? tn(r.visit_count, 'Been · {date}', 'Been {n} times · last {date}', { date: shortDate(beenOn) })
              : t('Been · {date}', { date: shortDate(beenOn) })}
          </p>
        )}
        <div className="row wrap">
          {!beenOn && picking === null && (
            <button type="button" disabled={busy} onClick={() => setPicking(today())}>
              {t('Mark as been')}
            </button>
          )}
          <a className="button secondary" href={mapLink(r)} target="_blank" rel="noreferrer">
            <Icon name="map" size={20} />
            {t('Open in Maps')}
          </a>
          <a className="button secondary" href={href('edit', { id: r.id })}>
            <Icon name="edit" size={20} />
            {t('Edit')}
          </a>
        </div>
      </header>

      {picking !== null && (
        <form className="card been-form" onSubmit={saveBeen}>
          <label className="field">
            {t('When did you go?')}
            <input type="date" required max={today()} value={picking} onChange={(e) => setPicking(e.target.value)} />
          </label>
          <div className="row wrap">
            <button type="submit" disabled={busy}>
              {t('Save')}
            </button>
            <button type="button" className="secondary" disabled={busy} onClick={() => setPicking(null)}>
              {t('Cancel')}
            </button>
          </div>
        </form>
      )}

      <ErrorText message={error} />

      {beenOn && <Visits place={r} onChange={setR} />}

      <div className="card stack">
        <h2>{t('Ratings')}</h2>
        <div className="rating-row">
          <span className="who">{t('You')}</span>
          <StarPicker value={stars ?? mine} disabled={busy} onChange={rate} />
        </div>
        <ErrorText message={rateError} />
        {(partner || theirs) && (
          <div className="rating-row">
            <span className="who">
              <Avatar name={(theirs ?? partner)!.name} tone={personTone(space, (theirs ?? partner)!.name)} />
              {(theirs ?? partner)!.name}
            </span>
            {theirs ? (
              <span className="stars-static" aria-label={t('{n} stars', { n: theirs.stars })}>
                {'★'.repeat(theirs.stars)}
                <span className="off">{'★'.repeat(5 - theirs.stars)}</span>
              </span>
            ) : (
              <span className="muted">{t('Not rated yet')}</span>
            )}
          </div>
        )}
      </div>

      {r.notes && (
        <div className="card stack tight">
          <h2>{t('Notes')}</h2>
          <p className="prewrap">{r.notes}</p>
        </div>
      )}

      <Comments place={r} onChange={setR} />

      <button type="button" className="link danger" disabled={busy} onClick={remove}>
        {t('Delete this place')}
      </button>
    </section>
  );
}
