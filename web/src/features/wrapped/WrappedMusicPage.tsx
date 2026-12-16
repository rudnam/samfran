// The song under the year's recap in the Android app (Places, January):
// uploaded here, kept on the server for the space, and played from the
// chosen second. No link leads here: it's opened at #/wrapped/music.
import { useEffect, useState } from 'react';
import { api, errorMessage, type WrappedMusic } from '../../api';
import { BackLink } from '../../components/BackLink';
import { ErrorText } from '../../components/ErrorText';
import { t } from '../../i18n';
import { href } from '../../router';

/** The recap shown in January is of the year before; until then, this year's. */
export function recapYear(now = new Date()): number {
  return now.getMonth() === 0 ? now.getFullYear() - 1 : now.getFullYear();
}

function clock(ms: number): string {
  const s = Math.round(ms / 1000);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

export function WrappedMusicPage() {
  const year = recapYear();
  const [music, setMusic] = useState<WrappedMusic | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [start, setStart] = useState('0:00');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    api.wrapped(year).then(
      (w) => {
        setMusic(w.music);
        if (w.music) setStart(clock(w.music.start_ms));
      },
      (err) => setError(errorMessage(err)),
    );
  }, [year]);

  async function save(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    setSaved(false);
    try {
      const m = file ? await api.uploadWrappedMusic(year, file, start) : await api.setWrappedMusicStart(year, start);
      setMusic(m);
      setFile(null);
      setSaved(true);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="stack">
      <BackLink href={href('us')} label="Us" />
      <h1 className="display">{t('Music for {year}', { year: String(year) })}</h1>
      <form className="card stack" onSubmit={save}>
        <p className="hint">
          {music ? t('A song is uploaded. It starts at {start}.', { start: clock(music.start_ms) }) : t('No song yet.')}
        </p>
        <label className="stack tight">
          <span>{t('Song (MP3 or M4A)')}</span>
          <input type="file" accept="audio/*" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </label>
        <label className="stack tight">
          <span>{t('Start from (minutes:seconds)')}</span>
          <input value={start} onChange={(e) => setStart(e.target.value)} inputMode="decimal" pattern="\d+(:\d{1,2}(\.\d+)?)?" />
        </label>
        <ErrorText message={error} />
        {saved && <p className="hint">{t('Saved.')}</p>}
        <div className="row wrap">
          <button type="submit" disabled={busy || (!file && !music)}>
            {t('Save')}
          </button>
          {music && (
            <audio controls preload="none" src={`${music.url}?v=${music.version}`}>
              {t('Song (MP3 or M4A)')}
            </audio>
          )}
        </div>
      </form>
    </section>
  );
}
