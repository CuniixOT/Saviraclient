import { ArrowRight, BellSlash, CaretDown, ChatCircleDots, Check, Copy, MagnifyingGlass, Play, Plus, Smiley, SidebarSimple, SignOut, UserMinus, UserPlus, UsersThree, X } from '@phosphor-icons/react';
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { chatsApi, friendsApi, unwrap, type Chat, type ChatMessage, type Friend, type Friends, type OwnStatus, type Person } from './api';
import { servers } from './servers';
import './friends.css';

type Props = { signedIn: boolean; me: { uuid: string; name: string } | null; onNotice: (message: string) => void; onPlayServer: (address: string) => void };
type Tab = 'friends' | 'chats' | 'requests';

const STATUSES: { id: OwnStatus; label: string; hint: string }[] = [
  { id: 'online', label: 'Online', hint: '' },
  { id: 'away', label: 'Abwesend', hint: '' },
  { id: 'busy', label: 'Nicht stören', hint: 'Keine Hinweise' },
  { id: 'invisible', label: 'Unsichtbar', hint: 'Offline zeigen' },
];
const OWN_LABEL: Record<OwnStatus, string> = { online: 'Online', away: 'Abwesend', busy: 'Nicht stören', invisible: 'Unsichtbar' };
const EMOJIS = ['😄', '😂', '🔥', '👍', '❤️', '😤', '🎉', 'gg'];

// The partner server for an address, for its name and colours.
const serverOf = (address: string | null) => {
  if (!address) return null;
  const host = address.toLowerCase().replace(/:\d+$/, '');
  return servers.find(s => host === s.address || host.endsWith(`.${s.address.replace(/^(mc|eu|play)\./, '')}`)) || null;
};
const serverName = (address: string | null) => serverOf(address)?.name || address || '';
const hue = (uuid: string) => parseInt(uuid.slice(0, 6), 16) % 360;
const ago = (at: number | null) => {
  if (!at) return '';
  const m = Math.max(0, Math.round((Date.now() - at) / 60000));
  if (m < 1) return 'gerade eben';
  if (m < 60) return `vor ${m} Min.`;
  const h = Math.round(m / 60);
  if (h < 24) return `vor ${h} Std.`;
  const d = Math.round(h / 24);
  return d === 1 ? 'vor 1 Tag' : `vor ${d} Tagen`;
};
const since = (at: number | null) => {
  if (!at) return '';
  const m = Math.max(0, Math.round((Date.now() - at) / 60000));
  return m < 60 ? `seit ${m} Min.` : `seit ${Math.floor(m / 60)} Std. ${m % 60} Min.`;
};
const clock = (at: number) => new Date(at).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' });
const dateLabel = (at: number | null) => at ? new Date(at).toLocaleDateString('de-DE', { day: 'numeric', month: 'short', year: 'numeric' }) : '—';

/** presence colour key: game, online, away, busy, offline. */
const tone = (p: Person) => !p.online ? 'offline' : p.presence === 'away' ? 'away' : p.presence === 'busy' ? 'busy' : p.activity === 'game' ? 'game' : 'online';
const activity = (p: Person) => {
  if (!p.online) return p.lastSeen ? `Zuletzt online ${ago(p.lastSeen)}` : 'Offline';
  const where = p.activity === 'game' ? (p.server ? `Spielt auf ${serverName(p.server)}` : 'Im Spiel') : 'Im Launcher';
  return p.presence === 'away' ? `Abwesend · ${where}` : p.presence === 'busy' ? `Nicht stören · ${where}` : where;
};
const presenceLabel = (p: Person) => !p.online ? 'Offline' : p.presence === 'away' ? 'Abwesend' : p.presence === 'busy' ? 'Nicht stören' : p.activity === 'game' ? 'Im Spiel' : 'Online';

function Avatar({ person, size = 38, dot = true }: { person: { uuid: string; name: string } & Partial<Person>; size?: number; dot?: boolean }) {
  return <span className="fp-av" style={{ width: size, height: size, fontSize: size * .37, background: `hsl(${hue(person.uuid)} 32% 30%)` }}>
    {person.name.slice(0, 1).toUpperCase()}
    {dot && 'online' in person && <i className={`fp-dot ${tone(person as Person)}`} />}
  </span>;
}

function GroupAvatar({ members }: { members: Person[] }) {
  return <span className="fp-gav">{members.slice(0, 3).map((m, i) => <span key={m.uuid} style={{ background: `hsl(${hue(m.uuid)} 32% 30%)`, left: [0, 14, 7][i], top: [0, 0, 14][i] }}>{m.name.slice(0, 1).toUpperCase()}</span>)}</span>;
}

/** Polls friends and chats while the user is signed in; shared by the page and the nav badge. */
export function useSocial(signedIn: boolean, fast = false) {
  const [friends, setFriends] = useState<Friends | null>(null);
  const [chats, setChats] = useState<Chat[] | null>(null);
  const [error, setError] = useState('');
  const refresh = useCallback(() => {
    if (!signedIn) return;
    unwrap(friendsApi.list()).then(next => { setFriends(next); setError(''); }).catch(e => setError(e.message));
    unwrap(chatsApi.list()).then(next => setChats(next.chats)).catch(() => {});
  }, [signedIn]);
  useEffect(() => {
    if (!signedIn) { setFriends(null); setChats(null); return; }
    refresh();
    const timer = setInterval(refresh, fast ? 8000 : 25000);
    return () => clearInterval(timer);
  }, [signedIn, fast, refresh]);
  // Muted chats and "do not disturb" add nothing to the badge.
  const busy = friends?.me.status === 'busy';
  const badge = busy ? 0 : (friends?.incoming.length ?? 0) + (chats ?? []).filter(c => !c.muted).reduce((sum, c) => sum + c.unread, 0);
  return { friends, setFriends, chats, setChats, error, refresh, badge };
}

export function FriendsPage({ signedIn, me, onNotice, onPlayServer }: Props) {
  const social = useSocial(signedIn, true);
  const { friends, setFriends, chats, refresh } = social;
  const [tab, setTab] = useState<Tab>('friends');
  const [reqTab, setReqTab] = useState<'in' | 'out'>('in');
  const [query, setQuery] = useState('');
  const [active, setActive] = useState<number | null>(null);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [draft, setDraft] = useState('');
  const [addName, setAddName] = useState('');
  const [statusOpen, setStatusOpen] = useState(false);
  const [info, setInfo] = useState(true);
  const [modal, setModal] = useState(false);
  const [groupName, setGroupName] = useState('');
  const [picked, setPicked] = useState<string[]>([]);
  const [invite, setInvite] = useState(false);
  const [inviteAddress, setInviteAddress] = useState('');
  const [emoji, setEmoji] = useState(false);
  const [busy, setBusy] = useState(false);
  const lastId = useRef(0);
  const scroller = useRef<HTMLDivElement>(null);

  const chat = chats?.find(c => c.id === active) || null;
  const partner = chat?.kind === 'dm' ? chat.members[0] || null : null;
  const friend = partner ? friends?.friends.find(f => f.uuid === partner.uuid) || null : null;
  const q = query.trim().toLowerCase();

  // Messages of the open chat: everything once, then only new ones every 3 s.
  useEffect(() => {
    setMessages([]); lastId.current = 0;
    if (!active) return;
    let stop = false;
    const pull = () => unwrap(chatsApi.messages(active, lastId.current)).then(({ messages: next }) => {
      if (stop || !next.length) return;
      lastId.current = next[next.length - 1].id;
      setMessages(list => [...list, ...next.filter(m => !list.some(x => x.id === m.id))]);
      void chatsApi.read(active).then(() => social.setChats(list => list?.map(c => c.id === active ? { ...c, unread: 0 } : c) ?? list));
    }).catch(() => {});
    void pull();
    const timer = setInterval(pull, 3000);
    return () => { stop = true; clearInterval(timer); };
  }, [active]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { scroller.current?.scrollTo({ top: scroller.current.scrollHeight }); }, [messages.length, active]);

  const run = <T,>(work: Promise<{ ok: true; data: T } | { ok: false; error: string }>, done?: (data: T) => void) => {
    setBusy(true);
    return unwrap(work).then(data => { done?.(data); return data; }).catch(e => { onNotice(e.message); return null; }).finally(() => setBusy(false));
  };
  const openDirect = (uuid: string) => run(chatsApi.direct(uuid), ({ id }) => { setActive(id); refresh(); });
  const sendRequest = () => {
    const name = addName.trim();
    if (!name) return;
    void run(friendsApi.request(name), next => { setFriends(next); setAddName(''); setReqTab('out'); onNotice(`Anfrage an ${name} gesendet.`); });
  };
  const setStatus = (status: OwnStatus) => { setStatusOpen(false); void run(friendsApi.setStatus(status), next => setFriends(next)); };
  const push = (message: ChatMessage) => { lastId.current = Math.max(lastId.current, message.id); setMessages(list => [...list, message]); refresh(); };
  const send = () => {
    const text = draft.trim();
    if (!text || !active) return;
    setDraft(''); setEmoji(false);
    void run(chatsApi.send(active, { text }), push);
  };
  const sendInvite = (address: string) => {
    const server = address.trim().toLowerCase();
    if (!server || !active) return;
    setInvite(false);
    void run(chatsApi.send(active, { server }), message => { push(message); onNotice(`Einladung zu ${serverName(server)} gesendet.`); });
  };
  const openInvite = () => {
    setInvite(open => !open);
    void unwrap(friendsApi.gameServer()).then(server => setInviteAddress(server || inviteAddress || servers[0].address)).catch(() => {});
  };
  const createGroup = () => {
    if (picked.length < 2) return;
    void run(chatsApi.group(groupName, picked), ({ id }) => { setModal(false); setActive(id); setTab('chats'); refresh(); onNotice('Gruppe erstellt.'); });
  };
  const removeFriend = (f: Person) => {
    if (!confirm(`${f.name} aus deiner Freundesliste entfernen?`)) return;
    void run(friendsApi.remove(f.uuid), next => { setFriends(next); setActive(null); onNotice(`${f.name} entfernt.`); });
  };
  const toggleMute = () => chat && run(chatsApi.mute(chat.id, !chat.muted), ({ muted }) => { social.setChats(list => list?.map(c => c.id === chat.id ? { ...c, muted } : c) ?? list); onNotice(muted ? 'Stummgeschaltet.' : 'Benachrichtigungen an.'); });
  const leaveGroup = () => chat && confirm(`Gruppe „${chat.name}“ verlassen?`) && run(chatsApi.leave(chat.id), () => { setActive(null); refresh(); onNotice('Gruppe verlassen.'); });

  const shown = useMemo(() => (friends?.friends ?? []).filter(f => !q || f.name.toLowerCase().includes(q)), [friends, q]);
  const online = shown.filter(f => f.online), offline = shown.filter(f => !f.online);
  const chatName = (c: Chat) => c.kind === 'group' ? c.name || 'Gruppe' : c.members[0]?.name || 'Chat';
  const shownChats = (chats ?? []).filter(c => !q || chatName(c).toLowerCase().includes(q));
  const unread = (chats ?? []).filter(c => !c.muted).reduce((sum, c) => sum + c.unread, 0);
  const incoming = friends?.incoming ?? [], outgoing = friends?.outgoing ?? [];
  const nameOf = (uuid: string | null, fallback: string | null) => uuid === me?.uuid ? 'Du' : fallback || chat?.members.find(m => m.uuid === uuid)?.name || 'Jemand';
  const preview = (c: Chat) => {
    const m = c.last;
    if (!m) return c.kind === 'group' ? 'Gruppe erstellt' : 'Noch keine Nachrichten';
    const who = m.sender === me?.uuid ? 'Du: ' : c.kind === 'group' && m.kind !== 'system' ? `${m.senderName}: ` : '';
    return who + (m.kind === 'invite' ? `Server-Einladung: ${serverName(m.server)}` : m.kind === 'system' ? systemText(m) : m.body);
  };
  const systemText = (m: ChatMessage) => m.body === 'created' ? `${nameOf(m.sender, m.senderName)} hat die Gruppe erstellt` : m.body === 'left' ? `${nameOf(m.sender, m.senderName)} hat die Gruppe verlassen` : m.body;
  const groupsWith = (uuid: string) => (chats ?? []).filter(c => c.kind === 'group' && c.members.some(m => m.uuid === uuid)).length;
  const myStatus = friends?.me.status ?? 'online';

  if (!signedIn) return <section className="page fp-empty glass"><UsersThree size={34} /><b>Freunde & Chats</b><p>Melde dich mit Microsoft an, um Freunde hinzuzufügen und mit ihnen zu schreiben.</p></section>;

  return <div className="fp">
    {/* ===== Sidebar ===== */}
    <aside className="fp-side" aria-label="Freunde und Chats">
      <div className="fp-me">
        <div className="fp-status-wrap">
          <button className="fp-status" aria-haspopup="listbox" aria-expanded={statusOpen} onClick={() => setStatusOpen(v => !v)}>
            {me && <span className="fp-av" style={{ width: 30, height: 30, fontSize: 12, background: `hsl(${hue(me.uuid)} 32% 30%)` }}>{me.name.slice(0, 1).toUpperCase()}<i className={`fp-dot own-${myStatus}`} /></span>}
            <span className="fp-me-copy"><b>{me?.name}</b><small className={`own-${myStatus}`}>{OWN_LABEL[myStatus]}</small></span>
            <CaretDown size={12} weight="bold" />
          </button>
          {statusOpen && <div className="fp-pop" role="listbox">
            {STATUSES.map(s => <button key={s.id} role="option" aria-selected={myStatus === s.id} className={myStatus === s.id ? 'sel' : ''} onClick={() => setStatus(s.id)}>
              <i className={`fp-sdot own-${s.id}`} /><span>{s.label}</span><small>{s.hint}</small>
            </button>)}
          </div>}
        </div>
        <button className="fp-ib" aria-label="Freund hinzufügen" title="Freund hinzufügen" onClick={() => { setTab('requests'); setReqTab('in'); }}><UserPlus size={17} /></button>
        <button className="fp-ib" aria-label="Gruppe erstellen" title="Gruppe erstellen" onClick={() => { setModal(true); setPicked([]); setGroupName(''); }}><ChatCircleDots size={17} /></button>
      </div>
      <label className="fp-search"><MagnifyingGlass size={14} /><input placeholder="Freunde & Chats suchen" value={query} onChange={e => setQuery(e.target.value)} aria-label="Freunde und Chats durchsuchen" /></label>
      <div className="fp-tabs" role="tablist">
        {([['friends', 'Freunde', online.length, ''], ['chats', 'Chats', unread, 'hot'], ['requests', 'Anfragen', incoming.length, 'red']] as const).map(([id, label, n, kind]) =>
          <button key={id} role="tab" aria-selected={tab === id} className={tab === id ? 'sel' : ''} onClick={() => setTab(id)}>{label}{n > 0 && <span className={`fp-badge ${kind}`}>{n}</span>}</button>)}
      </div>
      <div className="fp-list">
        {tab === 'friends' && <>
          {!friends && <p className="fp-hint">{social.error || 'Lädt …'}</p>}
          {friends && !friends.friends.length && <p className="fp-hint">Noch keine Freunde. Füge sie unter <b>Anfragen</b> über ihren Minecraft-Namen hinzu.</p>}
          {[['Online', online], ['Offline', offline]].map(([label, list]) => (list as Friend[]).length > 0 && <div key={label as string}>
            <span className="fp-group mono">{label as string} — {(list as Friend[]).length}</span>
            {(list as Friend[]).map(f => <button key={f.uuid} className={`fp-row ${partner?.uuid === f.uuid ? 'sel' : ''} ${f.online ? '' : 'off'}`} onClick={() => openDirect(f.uuid)}>
              <Avatar person={f} />
              <span className="fp-copy"><b>{f.name}</b><small className={`t-${tone(f)}`}>{activity(f)}</small></span>
              {f.server && <span className="fp-join mono">Joinbar</span>}
            </button>)}
          </div>)}
        </>}
        {tab === 'chats' && <>
          {!shownChats.length && <p className="fp-hint">Noch keine Chats. Klick auf einen Freund, um ihm zu schreiben, oder erstelle eine Gruppe.</p>}
          {shownChats.map(c => <button key={c.id} className={`fp-row ${active === c.id ? 'sel' : ''}`} onClick={() => setActive(c.id)}>
            {c.kind === 'group' ? <GroupAvatar members={c.members} /> : c.members[0] ? <Avatar person={c.members[0]} /> : <span className="fp-av" />}
            <span className="fp-copy">
              <span className="fp-line"><b>{chatName(c)}</b><small className="mono">{c.last ? clock(c.last.at) : ''}</small></span>
              <span className="fp-line"><small className={c.unread ? 'strong' : ''}>{preview(c)}</small>{c.muted ? <BellSlash size={12} /> : c.unread > 0 && <span className="fp-badge hot">{c.unread}</span>}</span>
            </span>
          </button>)}
        </>}
        {tab === 'requests' && <>
          <div className="fp-add">
            <b>Freund hinzufügen</b>
            <span><input placeholder="Minecraft-Name eingeben" maxLength={16} value={addName} onChange={e => setAddName(e.target.value.replace(/[^A-Za-z0-9_]/g, ''))} onKeyDown={e => { if (e.key === 'Enter') sendRequest(); }} aria-label="Minecraft-Name" />
              <button className={addName.trim() ? 'on' : ''} disabled={busy || !addName.trim()} onClick={sendRequest}>Senden</button></span>
          </div>
          <div className="fp-subtabs" role="tablist">
            <button role="tab" aria-selected={reqTab === 'in'} className={reqTab === 'in' ? 'sel' : ''} onClick={() => setReqTab('in')}>Eingehend · {incoming.length}</button>
            <button role="tab" aria-selected={reqTab === 'out'} className={reqTab === 'out' ? 'sel' : ''} onClick={() => setReqTab('out')}>Ausgehend · {outgoing.length}</button>
          </div>
          {(reqTab === 'in' ? incoming : outgoing).length === 0 && <p className="fp-hint center">{reqTab === 'in' ? 'Keine offenen Anfragen.' : 'Du hast keine Anfragen gesendet.'}</p>}
          {(reqTab === 'in' ? incoming : outgoing).map(r => <div key={r.uuid} className="fp-row static">
            <Avatar person={r} dot={false} />
            <span className="fp-copy"><b>{r.name}</b><small className="mono">{reqTab === 'in' ? ago(r.at) : `gesendet ${ago(r.at)}`}</small></span>
            {reqTab === 'in' ? <span className="fp-acts">
              <button className="fp-ok" aria-label={`${r.name} annehmen`} title="Annehmen" disabled={busy} onClick={() => run(friendsApi.accept(r.uuid), next => { setFriends(next); onNotice(`${r.name} ist jetzt dein Freund.`); })}><Check size={14} weight="bold" /></button>
              <button className="fp-ib sm" aria-label={`${r.name} ablehnen`} title="Ablehnen" disabled={busy} onClick={() => run(friendsApi.remove(r.uuid), next => { setFriends(next); onNotice(`Anfrage von ${r.name} abgelehnt.`); })}><X size={13} weight="bold" /></button>
            </span> : <button className="fp-btn" disabled={busy} onClick={() => run(friendsApi.remove(r.uuid), next => { setFriends(next); onNotice(`Anfrage an ${r.name} zurückgezogen.`); })}>Zurückziehen</button>}
          </div>)}
        </>}
      </div>
    </aside>

    {/* ===== Chat ===== */}
    <section className="fp-chat" aria-label="Chat">
      {!chat ? <div className="fp-none"><ChatCircleDots size={34} /><b>Wähle einen Freund oder Chat</b><p>Schreib Freunden, lade sie auf deinen Server ein oder tritt ihnen direkt bei.</p></div> : <>
        <header className="fp-head">
          {chat.kind === 'group' ? <span className="fp-gicon"><UsersThree size={18} /></span> : partner && <Avatar person={friend || partner} />}
          <span className="fp-copy">
            <b className="big">{chatName(chat)}</b>
            {chat.kind === 'group'
              ? <small>{chat.members.length + 1} Mitglieder · {chat.members.filter(m => m.online).length + 1} online</small>
              : partner && <small className={`t-${tone(friend || partner)}`}>{activity(friend || partner)}</small>}
          </span>
          {partner?.server && (friend || partner).online && <button className="fp-primary" onClick={() => onPlayServer(partner.server!)}><Play size={11} weight="fill" />Beitreten · {serverName(partner.server)}</button>}
          <div className="fp-invite-wrap">
            <button className="fp-btn" onClick={openInvite} title="Zu einem Server einladen"><ArrowRight size={14} />Einladen</button>
            {invite && <div className="fp-pop right">
              <span className="fp-pop-title mono">Server-Einladung senden</span>
              <span className="fp-invite-row"><input value={inviteAddress} onChange={e => setInviteAddress(e.target.value)} onKeyDown={e => { if (e.key === 'Enter') sendInvite(inviteAddress); }} aria-label="Server-Adresse" placeholder="Server-Adresse" /><button className="fp-ok" aria-label="Einladung senden" onClick={() => sendInvite(inviteAddress)}><ArrowRight size={13} weight="bold" /></button></span>
              {servers.slice(0, 5).map(s => <button key={s.id} onClick={() => sendInvite(s.address)}><span className="fp-srv" style={{ background: `linear-gradient(135deg, ${s.colors[0]}, ${s.colors[1]})` }}>{s.name.slice(0, 2)}</span><span>{s.name}</span><small>{s.address}</small></button>)}
            </div>}
          </div>
          <button className={`fp-ib ${info ? 'on' : ''}`} aria-pressed={info} aria-label="Infos ein-/ausblenden" onClick={() => setInfo(v => !v)}><SidebarSimple size={16} /></button>
        </header>
        <div className="fp-msgs" ref={scroller}>
          {messages.map((m, i) => {
            if (m.kind === 'system') return <div key={m.id} className="fp-sys mono">{systemText(m)}</div>;
            const mine = m.sender === me?.uuid, prev = messages[i - 1];
            const first = !prev || prev.sender !== m.sender || prev.kind === 'system' || m.at - prev.at > 5 * 60000;
            const srv = serverOf(m.server);
            return <div key={m.id} className={`fp-msg ${mine ? 'mine' : ''} ${first ? 'first' : ''}`}>
              {first && chat.kind === 'group' && !mine && <span className="fp-who" style={{ color: `hsl(${hue(m.sender || '000000')} 70% 70%)` }}>{m.senderName}</span>}
              {m.kind === 'text' ? <span className="fp-bubble">{m.body}<small className="mono">{clock(m.at)}</small></span>
                : <div className="fp-card">
                  <div className="fp-card-top" style={{ background: srv ? `linear-gradient(135deg, ${srv.colors[0]}, ${srv.colors[1]})` : 'linear-gradient(135deg, #2a2d36, #16171c)' }}><span className="mono">Server-Einladung</span></div>
                  <div className="fp-card-body">
                    <span className="fp-srv lg" style={{ background: srv ? `linear-gradient(135deg, ${srv.colors[0]}, ${srv.colors[1]})` : '#2a2d36' }}>{serverName(m.server).slice(0, 2)}</span>
                    <span className="fp-copy"><b>{serverName(m.server)}</b><small className="mono">{mine ? 'Du hast eingeladen' : `${m.senderName} lädt dich ein`} · {m.server}</small></span>
                    {mine ? <span className="fp-btn ghost">Gesendet</span> : <button className="fp-primary sm" onClick={() => onPlayServer(m.server!)}>Beitreten</button>}
                  </div>
                  <button className="fp-copyip" onClick={() => { void navigator.clipboard?.writeText(m.server || ''); onNotice('Server-Adresse kopiert.'); }}><Copy size={11} />{m.server}</button>
                </div>}
            </div>;
          })}
          {!messages.length && <p className="fp-hint center">Noch keine Nachrichten. Sag Hallo!</p>}
        </div>
        <div className="fp-compose">
          <button className="fp-ib ghost" aria-label="Server-Einladung senden" title="Server-Einladung senden" onClick={openInvite}><Plus size={17} /></button>
          <input placeholder={`Nachricht an ${chatName(chat)}`} value={draft} maxLength={500} onChange={e => setDraft(e.target.value)} onKeyDown={(e: KeyboardEvent) => { if (e.key === 'Enter') send(); }} aria-label="Nachricht schreiben" />
          <div className="fp-emoji-wrap">
            <button className="fp-ib ghost" aria-label="Emoji" onClick={() => setEmoji(v => !v)}><Smiley size={17} /></button>
            {emoji && <div className="fp-pop up">{EMOJIS.map(e => <button key={e} className="fp-emo" onClick={() => setDraft(d => `${d}${d && !d.endsWith(' ') ? ' ' : ''}${e}`)}>{e}</button>)}</div>}
          </div>
          <button className={`fp-send ${draft.trim() ? 'on' : ''}`} aria-label="Senden" disabled={!draft.trim()} onClick={send}><ArrowRight size={16} weight="bold" /></button>
        </div>
      </>}
    </section>

    {/* ===== Info ===== */}
    {chat && info && <aside className="fp-info" aria-label="Details">
      {chat.kind === 'dm' && partner && <>
        <div className="fp-cover" style={{ background: partner.server && serverOf(partner.server) ? `linear-gradient(135deg, ${serverOf(partner.server)!.colors[0]}, #131418)` : `linear-gradient(135deg, hsl(${hue(partner.uuid)} 32% 30%), #131418)` }} />
        <div className="fp-profile">
          <Avatar person={friend || partner} size={72} />
          <span className="fp-copy"><b className="huge">{partner.name}</b><small className={`t-${tone(friend || partner)}`}>{presenceLabel(friend || partner)}</small></span>
          <div className="fp-box"><span className="mono">Aktivität</span><b>{activity(friend || partner)}</b>{(friend || partner).since && <small className="mono">{since((friend || partner).since)}</small>}</div>
          <div className="fp-facts">
            <span><span>Freunde seit</span><b>{dateLabel(friend?.friendsSince ?? null)}</b></span>
            <span><span>Gemeinsame Gruppen</span><b>{groupsWith(partner.uuid)}</b></span>
          </div>
          <div className="fp-actions">
            {partner.server && (friend || partner).online && <button className="fp-btn wide" onClick={() => onPlayServer(partner.server!)}><Play size={12} weight="fill" />Beitreten</button>}
            <button className="fp-btn wide" onClick={toggleMute}><BellSlash size={14} />{chat.muted ? 'Stummschaltung aufheben' : 'Stummschalten'}</button>
            {friend && <button className="fp-btn wide danger" onClick={() => removeFriend(friend)}><UserMinus size={14} />Freund entfernen</button>}
          </div>
        </div>
      </>}
      {chat.kind === 'group' && <div className="fp-profile group">
        <span className="fp-copy"><small className="mono">Gruppenchat</small><b className="huge">{chat.name}</b><small>{chat.members.length + 1} Mitglieder</small></span>
        <div className="fp-members">
          {me && <div className="fp-row static"><Avatar person={{ uuid: me.uuid, name: me.name }} size={32} dot={false} /><span className="fp-copy"><b>{me.name} (du)</b><small className={`own-${myStatus}`}>{OWN_LABEL[myStatus]}</small></span></div>}
          {chat.members.map(m => <div key={m.uuid} className="fp-row static"><Avatar person={m} size={32} /><span className="fp-copy"><b>{m.name}</b><small className={`t-${tone(m)}`}>{activity(m)}</small></span></div>)}
        </div>
        <button className="fp-btn wide" onClick={toggleMute}><BellSlash size={14} />{chat.muted ? 'Stummschaltung aufheben' : 'Stummschalten'}</button>
        <button className="fp-btn wide" onClick={() => { setModal(true); setPicked([]); setGroupName(''); }}><Plus size={14} />Neue Gruppe</button>
        <button className="fp-btn wide danger" onClick={() => void leaveGroup()}><SignOut size={14} />Gruppe verlassen</button>
      </div>}
    </aside>}

    {modal && <>
      <div className="fp-scrim" onClick={() => setModal(false)} />
      <div className="fp-modal" role="dialog" aria-modal="true" aria-label="Gruppe erstellen">
        <span className="fp-line"><b className="huge">Gruppe erstellen</b><button className="fp-ib sm" aria-label="Schließen" onClick={() => setModal(false)}><X size={13} weight="bold" /></button></span>
        <input autoFocus maxLength={40} placeholder="Gruppenname, z. B. Bedwars-Team" value={groupName} onChange={e => setGroupName(e.target.value)} aria-label="Gruppenname" />
        <span className="mono fp-group">Freunde auswählen · {picked.length} gewählt</span>
        <div className="fp-pick">
          {!(friends?.friends.length) && <p className="fp-hint">Du brauchst mindestens zwei Freunde für eine Gruppe.</p>}
          {(friends?.friends ?? []).map(f => { const on = picked.includes(f.uuid); return <button key={f.uuid} role="checkbox" aria-checked={on} className={`fp-row ${on ? 'picked' : ''}`} onClick={() => setPicked(list => on ? list.filter(u => u !== f.uuid) : [...list, f.uuid])}>
            <Avatar person={f} size={32} /><span className="fp-copy"><b>{f.name}</b></span><span className={`fp-check ${on ? 'on' : ''}`}>{on && <Check size={12} weight="bold" />}</span>
          </button>; })}
        </div>
        <button className={`fp-primary block ${picked.length >= 2 ? '' : 'off'}`} disabled={picked.length < 2 || busy} onClick={createGroup}>Gruppe erstellen</button>
      </div>
    </>}
  </div>;
}
