// What the two of you use besides Places: picked once after signing up
// (Setup), changed later from the Us tab (FeaturesPage). Both apps hide what's
// off; nothing is deleted.
import { useState } from 'react';
import { api, errorMessage, type Features } from '../../api';
import { BackLink } from '../../components/BackLink';
import { ErrorText } from '../../components/ErrorText';
import { Skeleton } from '../../components/Overlay';
import { t, type Key } from '../../i18n';
import { href } from '../../router';
import { useSpace } from '../../space';
import { InviteLink } from './UsPage';

const choices: { key: keyof Features; label: Key; hint: Key }[] = [
  { key: 'shifts', label: 'Shifts', hint: "One person's work schedule, from a photo of the sheet" },
  { key: 'ride', label: 'Ride alarm', hint: 'Buzzes before your bus stop or station' },
  { key: 'locks', label: 'Locked apps', hint: 'Ask each other before opening some apps. On the Android app.' },
];

/** The features in the order the apps show them, e.g. "Places, Ride alarm". */
export function featureSummary(f: Features): string {
  return [t('Places'), ...choices.filter((c) => f[c.key]).map((c) => t(c.label))].join(', ');
}

function FeatureSwitches({ value, disabled, onChange }: { value: Features; disabled?: boolean; onChange: (f: Partial<Features>) => void }) {
  return (
    <div className="card setting-list">
      <label className="switch setting-switch">
        <span className="grow stack tight">
          <span className="setting-label">{t('Places')}</span>
          <span className="muted small">{t("Where you've been and want to go, with ratings")}</span>
        </span>
        <input type="checkbox" role="switch" checked disabled />
      </label>
      {choices.map((c) => (
        <label key={c.key} className="switch setting-switch">
          <span className="grow stack tight">
            <span className="setting-label">{t(c.label)}</span>
            <span className="muted small">{t(c.hint)}</span>
          </span>
          <input type="checkbox" role="switch" checked={value[c.key]} disabled={disabled} onChange={(e) => onChange({ [c.key]: e.target.checked })} />
        </label>
      ))}
    </div>
  );
}

/** Us › Features. */
export function FeaturesPage() {
  const { space, setSpace } = useSpace();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function change(f: Partial<Features>) {
    if (!space) return;
    const before = space;
    setBusy(true);
    setError('');
    setSpace({ ...space, features: { ...space.features, ...f } }); // the switch moves at once
    try {
      setSpace(await api.setFeatures(f));
    } catch (err) {
      setSpace(before);
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="stack">
      <BackLink href={href('us')} label="Us" />
      <h1 className="display">{t('Features')}</h1>
      {!space && <Skeleton rows={4} />}
      {space && <FeatureSwitches value={space.features} disabled={busy} onChange={change} />}
      <ErrorText message={error} />
    </section>
  );
}

/**
 * Right after the space is made: what you'll use, then inviting your
 * partner (skipped when they're in already).
 */
export function Setup({ onDone }: { onDone: () => void }) {
  const { space, setSpace } = useSpace();
  const [picked, setPicked] = useState<Features>(() => space?.features ?? { shifts: false, ride: true, locks: false });
  const [step, setStep] = useState<'features' | 'invite'>('features');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function save() {
    setBusy(true);
    setError('');
    try {
      const next = await api.setFeatures(picked);
      setSpace(next);
      if (next.members.length < 2) setStep('invite');
      else onDone();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  if (step === 'invite') {
    return (
      <section className="stack setup">
        <span className="muted small">{t('{n} of {total}', { n: 2, total: 2 })}</span>
        <h1 className="display">{t('Invite your partner')}</h1>
        <div className="card stack">
          {space && <InviteLink open={space.invite_link} onChange={() => api.space().then(setSpace, () => {})} titled={false} />}
        </div>
        <button type="button" className="secondary big" onClick={onDone}>
          {t('Done')}
        </button>
      </section>
    );
  }

  return (
    <section className="stack setup">
      <span className="muted small">{t('{n} of {total}', { n: 1, total: 2 })}</span>
      <h1 className="display">{t('What will you two use?')}</h1>
      <FeatureSwitches value={picked} onChange={(f) => setPicked((p) => ({ ...p, ...f }))} />
      <ErrorText message={error} />
      <button type="button" className="big" disabled={busy} onClick={save}>
        {t('Continue')}
      </button>
    </section>
  );
}
