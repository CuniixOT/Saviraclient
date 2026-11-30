import { ChatCircleDots, Check, Plus, UserPlus, X } from '@phosphor-icons/react';
import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { friendsApi, unwrap, type Friends } from './api';

type Props = { signedIn: boolean; onNotice: (message: string) => void; onOpen?: () => void };

// A tile with the first letters of the name, tinted by the uuid (no third-party head service).
function Head({ uuid, name }: { uuid: string; name: string }) {
  const hue = parseInt(uuid.slice(0, 6), 16) % 360;
  return <span className="fr-head" style={{ background: `hsl(${hue} 45% 34%)` }}>{name.slice(0, 2)}</span>;
}

const statusText = (f: Friends['friends'][number]) => {
  const where = f.status === 'game' ? (f.server ? `Spielt auf ${f.server}` : 'Im Spiel') : f.status === 'launcher' ? 'Im Launcher' : 'Offline';
  return f.presence === 'away' ? `Abwesend · ${where}` : f.presence === 'busy' ? `Nicht stören · ${where}` : where;
};

/** Friends on the Savira server: who is online, requests, adding by Minecraft name. */
export function FriendsCard({ signedIn, onNotice, onOpen }: Props) {
  const [data, setData] = useState<Friends | null>(null);
  const [error, setError] = useState('');
  const [adding, setAdding] = useState(false);
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    if (!signedIn) return;
    unwrap(friendsApi.list()).then(next => { setData(next); setError(''); }).catch(e => setError(e.message));
  }, [signedIn]);
  useEffect(() => {
    load();
    const timer = setInterval(load, 30_000);
    return () => clearInterval(timer);
  }, [load]);

  const run = (work: Promise<{ ok: true; data: Friends } | { ok: false; error: string }>, done?: string) => {
    setBusy(true);
    unwrap(work).then(next => { setData(next); setError(''); if (done) onNotice(done); }).catch(e => onNotice(e.message)).finally(() => setBusy(false));
  };
  const submit = (event: FormEvent) => {
    event.preventDefault();
    const value = name.trim();
    if (!value) return;
    run(friendsApi.request(value), `Anfrage an ${value} gesendet.`);
    setName(''); setAdding(false);
  };

  const online = data?.friends.filter(f => f.online).length ?? 0;
  return <section className="hs-card hs-friends glass" aria-label="Freunde">
    <header>
      <span><b>Freunde</b>{data && <small className="mono">{online} online</small>}</span>
      {signedIn && onOpen && <button className="hs-round" aria-label="Alle Freunde und Chats" title="Freunde & Chats" onClick={onOpen}><ChatCircleDots size={12} weight="bold" /></button>}
      {signedIn && <button className="hs-round" aria-label="Freund hinzufügen" title="Freund hinzufügen" aria-expanded={adding} onClick={() => setAdding(v => !v)}>
        {adding ? <X size={12} weight="bold" /> : <Plus size={12} weight="bold" />}
      </button>}
    </header>
    {!signedIn && <p>Melde dich mit Microsoft an, um Freunde hinzuzufügen.</p>}
    {adding && <form className="fr-add" onSubmit={submit}>
      <input autoFocus maxLength={16} placeholder="Minecraft-Name" value={name} onChange={e => setName(e.target.value.replace(/[^A-Za-z0-9_]/g, ''))} aria-label="Minecraft-Name" />
      <button type="submit" disabled={busy || !name.trim()}><UserPlus size={13} weight="bold" />Senden</button>
    </form>}
    {signedIn && error && !data && <p>{error}</p>}
    {data && <div className="fr-list">
      {data.incoming.map(r => <div key={r.uuid} className="fr-row fr-request">
        <Head uuid={r.uuid} name={r.name} />
        <span className="fr-copy"><b>{r.name}</b><small>Möchte dein Freund sein</small></span>
        <button className="fr-btn ok" aria-label={`${r.name} annehmen`} title="Annehmen" disabled={busy} onClick={() => run(friendsApi.accept(r.uuid), `${r.name} ist jetzt dein Freund.`)}><Check size={12} weight="bold" /></button>
        <button className="fr-btn" aria-label={`${r.name} ablehnen`} title="Ablehnen" disabled={busy} onClick={() => run(friendsApi.remove(r.uuid))}><X size={12} weight="bold" /></button>
      </div>)}
      {data.friends.map(f => <div key={f.uuid} className={`fr-row ${f.online ? 'on' : ''}`}>
        <Head uuid={f.uuid} name={f.name} />
        <span className="fr-copy"><b>{f.name}</b><small><i className={`fr-dot ${f.status}`} />{statusText(f)}</small></span>
        <button className="fr-btn ghost" aria-label={`${f.name} entfernen`} title="Entfernen" disabled={busy} onClick={() => { if (confirm(`${f.name} aus deiner Freundesliste entfernen?`)) run(friendsApi.remove(f.uuid)); }}><X size={12} weight="bold" /></button>
      </div>)}
      {data.outgoing.map(r => <div key={r.uuid} className="fr-row fr-out">
        <Head uuid={r.uuid} name={r.name} />
        <span className="fr-copy"><b>{r.name}</b><small>Anfrage gesendet</small></span>
        <button className="fr-btn ghost" aria-label={`Anfrage an ${r.name} zurückziehen`} title="Zurückziehen" disabled={busy} onClick={() => run(friendsApi.remove(r.uuid))}><X size={12} weight="bold" /></button>
      </div>)}
      {!data.friends.length && !data.incoming.length && !data.outgoing.length && <p>Noch keine Freunde. Füge sie mit <b>+</b> über ihren Minecraft-Namen hinzu. Sie müssen sich einmal im Savira-Launcher angemeldet haben.</p>}
    </div>}
  </section>;
}
