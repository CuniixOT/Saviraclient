import { ArrowClockwise, ArrowUpRight, CaretLeft, CaretRight, CaretUp, Check, ClipboardText, Copy, FolderOpen, Moon, Play, Stack, Sun, SunHorizon, Ticket, Warning } from '@phosphor-icons/react';
import { useEffect, useMemo, useRef, useState, type CSSProperties, type MouseEvent as ReactMouseEvent } from 'react';
import { SkinStage } from './SkinStage';
import { newsApi, profilesApi, unwrap, type ChangelogEntry, type ServerStatus, type State } from './api';
import { news as bundledNews } from './news';
import { loaderLabel, ProfileIcon } from './profileUi';
import { servers } from './servers';
import { QuestRow, readyTiers, claimableQuests, resetIn, TierStrip, XpBar, type SeasonState } from './season';
import chestImage from './assets/rewards/chest.png';

type Props = {
  state: State;
  pending: string;
  locked: boolean;
  season: SeasonState;
  onLaunch: () => void;
  onProfile: (profileId: string) => void;
  onProfiles: () => void;
  onServers: () => void;
  onSeason: () => void;
  onNews: () => void;
  onPlayServer: (address: string) => void;
  onFolder: () => void;
  onNotice: (message: string) => void;
  onSkinAnimation: () => void;
};

export const LAST_SERVER_KEY = 'savira-last-server';
const SCENE_KEY = 'savira-scene';
type LastServer = { address: string; at: number };
type Scene = 'tag' | 'abend' | 'nacht';
type Slide = { title: string; tag: string; tagCol: string; tagFg: string; date: string; image: string };
const readLast = (): LastServer | null => { try { return JSON.parse(localStorage.getItem(LAST_SERVER_KEY) || 'null'); } catch { return null; } };
// The scene follows the clock until the player picks one.
const sceneByClock = (): Scene => { const h = new Date().getHours(); return h >= 7 && h < 17 ? 'tag' : h >= 17 && h < 21 ? 'abend' : 'nacht'; };
const readScene = (): Scene => { try { const s = localStorage.getItem(SCENE_KEY); return s === 'tag' || s === 'abend' || s === 'nacht' ? s : sceneByClock(); } catch { return sceneByClock(); } };
const greeting = () => { const h = new Date().getHours(); return h >= 5 && h < 11 ? 'Guten Morgen' : h >= 11 && h < 18 ? 'Guten Tag' : 'Guten Abend'; };
const SCENES: Record<Scene, { label: string; Icon: typeof Sun; orb: { x: number; y: number; col: string; halo: string; glow: string }; far: string; near: string; cloudTop: string; cloudBot: string; glowChar: string }> = {
  tag: { label: 'Tag', Icon: Sun, orb: { x: 79, y: 220, col: '#ffe27a', halo: 'rgba(255,226,122,0.25)', glow: 'rgba(255,226,122,0.55)' }, far: '#5b8fd0', near: '#3f6fb0', cloudTop: '#ffffff', cloudBot: '#dfe9f6', glowChar: 'rgba(255,255,255,0.18)' },
  abend: { label: 'Abend', Icon: SunHorizon, orb: { x: 80, y: 330, col: '#ffb35c', halo: 'rgba(255,150,80,0.25)', glow: 'rgba(255,120,70,0.6)' }, far: '#4a2454', near: '#2e173a', cloudTop: '#ffc9a8', cloudBot: '#e59585', glowChar: 'rgba(255,170,110,0.22)' },
  nacht: { label: 'Nacht', Icon: Moon, orb: { x: 80, y: 230, col: '#e9ecf4', halo: 'rgba(233,236,244,0.08)', glow: 'rgba(180,200,255,0.25)' }, far: '#16214a', near: '#0d1430', cloudTop: '#3a4a7a', cloudBot: '#2b3863', glowChar: 'rgba(120,150,255,0.16)' },
};
const FAR = 'polygon(0% 100%, 0% 35%, 7% 35%, 7% 24%, 14% 24%, 14% 40%, 21% 40%, 21% 25%, 24% 25%, 24% 35%, 31% 35%, 31% 26%, 37% 26%, 37% 38%, 41% 38%, 41% 22%, 45% 22%, 45% 39%, 48% 39%, 48% 31%, 55% 31%, 55% 21%, 58% 21%, 58% 34%, 65% 34%, 65% 51%, 71% 51%, 71% 68%, 78% 68%, 78% 70%, 83% 70%, 83% 64%, 87% 64%, 87% 70%, 100% 70%, 100% 100%)';
const NEAR = 'polygon(0% 100%, 0% 64%, 7% 64%, 7% 74%, 11% 74%, 11% 58%, 14% 58%, 14% 72%, 20% 72%, 20% 61%, 27% 61%, 27% 44%, 33% 44%, 33% 27%, 39% 27%, 39% 35%, 43% 35%, 43% 29%, 46% 29%, 46% 15%, 79% 15%, 79% 33%, 82% 33%, 82% 16%, 85% 16%, 85% 22%, 91% 22%, 91% 30%, 94% 30%, 94% 18%, 97% 18%, 97% 15%, 100% 15%, 100% 100%)';
const STARS = [[8, 10], [16, 24], [24, 8], [31, 30], [42, 14], [53, 6], [61, 22], [70, 12], [78, 28], [86, 9], [92, 20], [12, 40], [88, 38], [48, 34], [36, 46], [66, 44]];
const CLOUDS = [{ top: 250, w: 108, op: .95, dur: 70, delay: -10 }, { top: 330, w: 72, op: .75, dur: 95, delay: -55 }, { top: 215, w: 60, op: .55, dur: 120, delay: -80 }, { top: 390, w: 84, op: .6, dur: 85, delay: -30 }];
const FLIES = [[16, 53], [80, 48], [47, 54], [87, 66], [10, 71], [57, 73]];
const TAG_COLORS: Record<string, [string, string]> = { client: ['var(--lime)', 'var(--on-lime)'], minecraft: ['#6fb8ff', '#06182b'], mojang: ['#b48cff', '#1a1030'] };
const SOURCE_LABEL: Record<string, string> = { client: 'Savira', minecraft: 'Minecraft', mojang: 'Mojang' };
const formatDate = (iso: string | null) => iso ? new Date(iso).toLocaleDateString('de-DE', { day: 'numeric', month: 'short' }) : '';
// Changelog lines get a sign: + new, ~ fixed or changed, − removed.
const sign = (text: string): ['+' | '~' | '−', string] => /^(behoben|geändert|verbessert|schneller)/i.test(text) ? ['~', '#6fb8ff'] : /^(entfernt|weg)/i.test(text) ? ['−', '#ff8a6b'] : ['+', 'var(--lime)'];
const bundledSlides: Slide[] = bundledNews.filter(item => item.image).slice(0, 3).map(item => ({ title: item.title, tag: item.kicker, tagCol: 'var(--lime)', tagFg: 'var(--on-lime)', date: item.date, image: item.image! }));

function Cloud({ w, top, op, dur, delay, scene }: { w: number; top: number; op: number; dur: number; delay: number; scene: Scene }) {
  const h = w / 6, s = SCENES[scene];
  return <div className="hs-cloud" style={{ top, width: w, height: h * 2.5, opacity: op, animationDuration: `${dur}s`, animationDelay: `${delay}s` }}>
    <span style={{ left: w / 6, top: 0, width: w / 2, height: h, background: s.cloudTop }} />
    <span style={{ left: 0, top: h, width: w, height: h, background: s.cloudTop }} />
    <span style={{ left: w / 12, top: h * 2, width: w * 5 / 6, height: h / 2, background: s.cloudBot }} />
  </div>;
}

/**
 * Start page "K4": a pixel stage (day, evening, night) with the 3D figure, the start console with
 * profile, play button and Quick Play; on the right friends, news and patch notes, and the invite
 * banner. Daily Quests and the Season Pass open from the tabs on the right edge.
 */
export function LauncherHome({ state, pending, locked, season: seasonState, onLaunch, onProfile, onProfiles, onServers, onSeason, onNews, onPlayServer, onFolder, onNotice, onSkinAnimation }: Props) {
  const { season, claimQuest, claimTier } = seasonState;
  const [picker, setPicker] = useState(false);
  const [panel, setPanel] = useState<'daily' | 'season' | null>(null);
  const [scene, setScene] = useState<Scene>(readScene);
  const [par, setPar] = useState(0);
  const [status, setStatus] = useState<ServerStatus | null | 'offline'>(null);
  const [tab, setTab] = useState<'news' | 'patch'>('news');
  const [slides, setSlides] = useState<Slide[]>(bundledSlides);
  const [changelog, setChangelog] = useState<ChangelogEntry[]>([]);
  const [slide, setSlide] = useState(0);
  const [seen, setSeen] = useState<Record<number, boolean>>({ 0: true });
  const [paused, setPaused] = useState(false);
  const pickerRef = useRef<HTMLDivElement>(null);
  const lastMove = useRef(0);
  const name = state.account?.name || 'Steve';
  const profile = state.settings.profiles.find(item => item.id === state.settings.selectedProfileId) || state.settings.profiles[0];
  const phase = state.status.phase;
  const loading = phase === 'preparing' || phase === 'installing';
  const failed = phase === 'error';
  const progress = Math.max(0, Math.min(100, Math.round(state.status.progress)));
  // Quick Play: the server last joined through the launcher, else a partner server to try.
  const last = readLast();
  const quick = (last && servers.find(item => item.address === last.address)) || servers[0];
  const quickAddress = last?.address || quick.address;
  const quickName = last && !servers.some(item => item.address === last.address) ? last.address : quick.name;

  useEffect(() => {
    if (!picker) return;
    const close = (event: MouseEvent | KeyboardEvent) => {
      if (event instanceof KeyboardEvent ? event.key === 'Escape' : !pickerRef.current?.contains(event.target as Node)) setPicker(false);
    };
    window.addEventListener('mousedown', close); window.addEventListener('keydown', close);
    return () => { window.removeEventListener('mousedown', close); window.removeEventListener('keydown', close); };
  }, [picker]);
  useEffect(() => {
    let cancelled = false;
    setStatus(null);
    profilesApi.serverPing(quickAddress).then(result => { if (!cancelled) setStatus(result.ok ? result.data : 'offline'); }).catch(() => { if (!cancelled) setStatus('offline'); });
    return () => { cancelled = true; };
  }, [quickAddress]);
  // News with pictures from the live feed (Savira, minecraft.net, Mojang) and Savira's changelog.
  useEffect(() => {
    unwrap(newsApi.feed()).then(feed => {
      const live = feed.items.filter(item => item.type === 'news' && item.image).slice(0, 3).map(item => ({ title: item.title, tag: SOURCE_LABEL[item.src] ?? 'News', tagCol: TAG_COLORS[item.src]?.[0] ?? 'var(--lime)', tagFg: TAG_COLORS[item.src]?.[1] ?? 'var(--on-lime)', date: formatDate(item.date), image: item.image! }));
      if (live.length) setSlides(live);
      setChangelog(feed.changelog.slice(0, 4));
    }).catch(() => { /* The bundled news stay. */ });
  }, []);
  const pickScene = (next: Scene) => { setScene(next); try { localStorage.setItem(SCENE_KEY, next); } catch { /* Only a convenience. */ } };
  const onMove = (event: ReactMouseEvent<HTMLElement>) => {
    const now = performance.now();
    if (now - lastMove.current < 40) return;
    lastMove.current = now;
    const rect = event.currentTarget.getBoundingClientRect();
    setPar(((event.clientX - rect.left) / rect.width) * 2 - 1);
  };

  const live = status && status !== 'offline' ? status : null;
  const questsReady = claimableQuests(season), tiersReady = readyTiers(season);
  const togglePanel = (next: 'daily' | 'season') => setPanel(current => current === next ? null : next);
  const copyIp = () => navigator.clipboard.writeText(quickAddress).then(() => onNotice('Server-IP kopiert.'), () => onNotice(quickAddress));
  const s = SCENES[scene];
  const active = slides.length ? slide % slides.length : 0;
  const current = slides[active];
  const go = (i: number) => { setSlide(i); setSeen(prev => ({ ...prev, [i]: true })); };
  const others = useMemo(() => slides.map((item, i) => ({ item, i })).filter(({ i }) => i !== active), [slides, active]);

  const launch = pending === 'login' ? { label: 'Anmelden …', sub: 'Microsoft-Fenster ist offen', cls: 'idle' }
    : loading ? { label: `Lädt ${progress}%`, sub: state.status.message || 'Wird vorbereitet …', cls: 'load' }
    : phase === 'running' ? { label: 'Läuft', sub: `Minecraft ${profile.version} · ${profile.name}`, cls: 'running' }
    : failed ? { label: 'Erneut', sub: 'Start fehlgeschlagen', cls: 'failed' }
    : state.account ? { label: 'Spielen', sub: `Minecraft ${profile.version} · ${profile.name}`, cls: 'idle' }
    : { label: 'Anmelden', sub: 'Mit Microsoft anmelden', cls: 'idle' };

  return <div className="hs-page page-enter">
    <img className="hs-backdrop" src={current?.image} alt="" aria-hidden="true" />

    <section className="hs-stage" aria-label="Spielen" onMouseMove={onMove} onMouseLeave={() => setPar(0)} style={{ '--par': par } as CSSProperties}>
      <div className={`hs-sky night ${scene === 'nacht' ? 'on' : ''}`} />
      <div className={`hs-sky dusk ${scene === 'abend' ? 'on' : ''}`} />
      <div className={`hs-sky day ${scene === 'tag' ? 'on' : ''}`} />
      <div className="hs-stars" aria-hidden="true" style={{ opacity: scene === 'nacht' ? 1 : scene === 'abend' ? .35 : 0 }}>
        {STARS.map(([x, y], i) => <span key={i} style={{ left: `${x}%`, top: `${y}%`, animationDelay: `${-(i * .37) % 3}s` }} />)}
      </div>
      <div className="hs-orb" aria-hidden="true" style={{ left: `${s.orb.x}%`, top: s.orb.y, background: s.orb.col, boxShadow: `0 0 0 10px ${s.orb.halo}, 0 0 80px 20px ${s.orb.glow}` }}>
        {scene === 'nacht' && <><i style={{ left: 14, top: 16, width: 14, height: 14 }} /><i style={{ left: 44, top: 40, width: 18, height: 12 }} /><i style={{ left: 22, top: 50, width: 10, height: 10 }} /></>}
      </div>
      <div className="hs-clouds" aria-hidden="true">{CLOUDS.map((c, i) => <Cloud key={i} {...c} scene={scene} />)}</div>
      <div className="hs-mountains far" aria-hidden="true" style={{ background: s.far, clipPath: FAR }} />
      <div className="hs-mountains near" aria-hidden="true" style={{ background: s.near, clipPath: NEAR }} />
      <div className="hs-fog" aria-hidden="true" />
      <div className="hs-flies" aria-hidden="true" style={{ opacity: scene === 'tag' ? 0 : 1 }}>{FLIES.map(([x, y], i) => <span key={i} style={{ left: `${x}%`, top: `${y}%`, animationDelay: `${-i * .8}s` }} />)}</div>
      <div className="hs-char-glow" aria-hidden="true" style={{ background: `radial-gradient(closest-side, ${s.glowChar}, rgba(0,0,0,0))` }} />
      <div className="hs-figure">
        <SkinStage skin={state.account?.skin || null} name={name} paused={phase === 'running'} animated={state.settings.emotes} cape={state.cape ?? null} maxModel={1150} />
      </div>

      <div className="hs-head">
        <span className="mono hs-online"><i />{live ? `${live.online.toLocaleString('de-DE')} Spieler online · ${quickName}` : 'Savira PvP Client'}</span>
        <h1>{greeting()},<br />{name}.</h1>
      </div>
      <div className="hs-controls">
        <div className="hs-tod" role="radiogroup" aria-label="Tageszeit der Szene">
          {(Object.keys(SCENES) as Scene[]).map(key => { const { label, Icon } = SCENES[key]; return <button key={key} role="radio" aria-checked={scene === key} className={scene === key ? 'active' : ''} onClick={() => pickScene(key)}><Icon size={14} weight="bold" />{label}</button>; })}
        </div>
        <button className="hs-anim" role="switch" aria-checked={state.settings.emotes} aria-label="Skin-Animation" disabled={locked} onClick={onSkinAnimation}>
          Skin-Animation<span className={`hs-switch ${state.settings.emotes ? 'on' : ''}`}><i /></span>
        </button>
      </div>

      <div className="hs-console-wrap">
        {failed && <p className="hs-alert" role="alert"><Warning size={15} weight="fill" />{state.status.message}</p>}
        <div className="hs-console">
          <div className="profile-picker" ref={pickerRef}>
            <button className="hs-profile" disabled={locked} aria-haspopup="listbox" aria-expanded={picker} onClick={() => setPicker(open => !open)}>
              <ProfileIcon profile={profile} size={44} />
              <span><b>{profile.name}</b><small className="mono">{loaderLabel(profile)}</small></span>
              <CaretUp size={13} weight="bold" className={picker ? '' : 'down'} />
            </button>
            {picker && <div className="picker-menu hs-picker" role="listbox" aria-label="Spielprofil">
              <span className="mono hs-picker-label">Profil wählen</span>
              {state.settings.profiles.map(item => <button role="option" aria-selected={item.id === profile.id} key={item.id} onClick={() => { setPicker(false); if (item.id !== profile.id) onProfile(item.id); }}>
                <ProfileIcon profile={item} size={34} />
                <span className="picker-copy"><strong>{item.name}</strong><small className="mono">{loaderLabel(item)}</small></span>
                {item.id === profile.id && <Check size={14} weight="bold" />}
              </button>)}
              <button className="picker-manage" onClick={() => { setPicker(false); onProfiles(); }}>Profile verwalten<span>→</span></button>
            </div>}
          </div>
          <button className={`hs-launch ${launch.cls}`} disabled={locked} onClick={onLaunch} aria-live="polite">
            <span className="hs-launch-fill" aria-hidden="true" style={{ width: loading ? `${progress}%` : 0 }} />
            {launch.cls === 'idle' && <span className="hs-shine" aria-hidden="true" />}
            <span className="hs-launch-copy">
              {launch.cls === 'idle' && <Play size={18} weight="fill" />}
              {launch.cls === 'failed' && <ArrowClockwise size={18} weight="bold" />}
              <span><b className="px">{launch.label}</b><small className="mono">{launch.sub}</small></span>
            </span>
          </button>
          <button className="hs-folder" aria-label="Spielordner öffnen" title="Spielordner öffnen" onClick={onFolder}><FolderOpen size={18} /></button>
        </div>
        <div className="hs-quick">
          {live?.icon ? <img src={live.icon} alt="" /> : <span className="hs-quick-icon" style={{ background: `linear-gradient(135deg, ${quick.colors[0]}, ${quick.colors[1]})` }}>{quick.name.slice(0, 2)}</span>}
          <span className="mono hs-quick-label">Quick Play</span><b>{quickName}</b>
          <span className="mono hs-quick-ping"><i className={live ? 'on' : ''} />{live ? `${live.ms} ms` : status === 'offline' ? 'offline' : '…'}</span>
          <button className="hs-quick-join" disabled={locked} onClick={() => onPlayServer(quickAddress)}>Joinen</button>
          <button className="hs-quick-round" aria-label="Server-IP kopieren" title="IP kopieren" onClick={copyIp}><Copy size={12} /></button>
          <button className="hs-quick-round" aria-label="Anderen Server wählen" title="Anderen Server wählen" onClick={onServers}><CaretRight size={12} weight="bold" /></button>
        </div>
      </div>
    </section>

    <aside className="hs-side">
      <section className="hs-card hs-friends glass" aria-label="Freunde">
        <header><span><b>Freunde</b><small className="mono">Bald</small></span></header>
        <p>Die Freundesliste kommt mit dem Savira-Server. Dann siehst du hier, wer online ist, und kannst direkt beitreten.</p>
      </section>

      <section className="hs-card hs-news glass" aria-label="Neuigkeiten" onMouseEnter={() => setPaused(true)} onMouseLeave={() => setPaused(false)}>
        <header>
          <b>Neuigkeiten</b>
          <span className="hs-news-tools">
            <span className="hs-seg" role="tablist" aria-label="Ansicht">
              <button role="tab" aria-selected={tab === 'news'} className={tab === 'news' ? 'active' : ''} onClick={() => setTab('news')}>News</button>
              <button role="tab" aria-selected={tab === 'patch'} className={tab === 'patch' ? 'active' : ''} onClick={() => setTab('patch')}>Patchnotes</button>
            </span>
            <button className="hs-round" aria-label="Alle Neuigkeiten" title="Alle Neuigkeiten" onClick={onNews}><ArrowUpRight size={12} weight="bold" /></button>
          </span>
        </header>
        {tab === 'news' && current && <>
          <div className="hs-slide">
            <img key={current.image} className="kb" src={current.image} alt="" draggable={false} />
            <span className="hs-slide-shade" />
            <div className="hs-slide-bars">{slides.map((item, i) => <button key={item.title} aria-label={item.title} onClick={() => go(i)}><span>
              {i < active && <i className="done" />}
              {i === active && <i key={active} className={`seg ${paused ? 'paused' : ''}`} onAnimationEnd={() => go((active + 1) % slides.length)} />}
            </span></button>)}</div>
            <div className="hs-slide-copy">
              <span><span className="mono hs-tag" style={{ background: current.tagCol, color: current.tagFg }}>{current.tag}</span><small className="mono">{current.date}</small></span>
              <button className="hs-slide-title" onClick={onNews}>{current.title}</button>
              <span className="hs-slide-nav">
                <button aria-label="Vorherige News" onClick={() => go((active + slides.length - 1) % slides.length)}><CaretLeft size={12} weight="bold" /></button>
                <button aria-label="Nächste News" onClick={() => go((active + 1) % slides.length)}><CaretRight size={12} weight="bold" /></button>
              </span>
            </div>
          </div>
          <div className="hs-rows">{others.map(({ item, i }) => <button key={item.title} className="hs-row" onClick={() => go(i)}>
            <span className="hs-row-pic"><img src={item.image} alt="" draggable={false} /></span>
            <span className="hs-row-copy"><span><i style={{ background: item.tagCol }} /><small className="mono">{item.tag} · {item.date}</small></span><b>{item.title}</b></span>
            {!seen[i] && <span className="hs-unread" aria-label="Ungelesen" />}
          </button>)}</div>
        </>}
        {tab === 'patch' && <div className="hs-patches">
          {changelog.length ? changelog.map((entry, n) => <div key={entry.id} className={`hs-patch ${n === 0 ? 'current' : ''}`}>
            <span className="hs-patch-head"><span><span className="mono hs-ver">{entry.version}</span><b>{entry.title}</b></span><small className="mono">{formatDate(entry.date)}</small></span>
            <span className="hs-patch-items">{(entry.items.length ? entry.items : ['Keine Notizen zu dieser Version.']).slice(0, 4).map((text, k) => { const [sym, col] = sign(text); return <span key={k}><em className="mono" style={{ color: col }}>{sym}</em>{text}</span>; })}</span>
          </div>) : <p className="hs-empty">Patchnotes werden geladen …</p>}
        </div>}
      </section>

      <section className="hs-invite" aria-label="Freunde einladen">
        <span className="hs-invite-bar" aria-hidden="true" />
        <div className="cs-dots hs-invite-dots" aria-hidden="true" />
        <div className="hs-invite-glow" aria-hidden="true" />
        <img className="hs-invite-chest" src={chestImage} alt="" draggable={false} />
        <span className="px hs-invite-sticker">Kommt bald!</span>
        <div className="hs-invite-copy">
          <span className="px">Lade Freunde zu Savira ein</span>
          <b><em>Gratis-Cape</em> für dich</b>
          <p>Einladungen starten mit dem Savira-Server: Dein Freund bekommt dann <strong>3 Kisten</strong> gratis.</p>
          <button disabled><Stack size={13} weight="bold" />Bald verfügbar</button>
        </div>
      </section>
    </aside>

    {season && <>
      <div className="edge-tabs">
        <button className={`edge-tab ${panel === 'daily' ? 'open' : ''}`} aria-label="Daily Quests" aria-expanded={panel === 'daily'} onClick={() => togglePanel('daily')}>
          <span className="edge-icon"><ClipboardText size={14} weight="bold" /></span><span className="mono edge-label">Daily Quests</span>
          {questsReady > 0 && <span className="edge-dot" />}
        </button>
        <button className={`edge-tab ${panel === 'season' ? 'open' : ''}`} aria-label="Season Pass" aria-expanded={panel === 'season'} onClick={() => togglePanel('season')}>
          <span className="edge-icon amber"><Ticket size={14} weight="bold" /></span><span className="mono edge-label">Season Pass</span>
          {tiersReady > 0 && <span className="edge-count mono">{tiersReady}</span>}
        </button>
      </div>
      {panel === 'daily' && <section className="edge-panel" aria-label="Daily Quests">
        <header><b>Daily Quests</b><small className="mono">{resetIn(season.dailyResetAt)}</small></header>
        {season.daily.map(quest => <QuestRow key={quest.id} quest={quest} onClaim={claimQuest} />)}
        <p className="edge-foot">Quest-XP fließt direkt in deinen Season Pass.</p>
      </section>}
      {panel === 'season' && <section className="edge-panel season-mini" aria-label="Season Pass">
        <header><span><b>Season Pass</b><small className="mono">{season.season.name} · endet in {season.season.endsInDays} Tagen</small></span><span className="level-pill"><b>{season.level}</b><small className="mono">Level</small></span></header>
        <XpBar season={season} />
        <TierStrip season={season} />
        {(() => { const ready = season.tiers.find(t => t.free.ready); return ready && <div className="reward-ready">
          <span className="reward-gift"><Ticket size={15} weight="bold" /></span>
          <span><b>Belohnung bereit</b><small>Level {ready.level}: {ready.free.qty} {ready.free.name}</small></span>
          <button onClick={() => claimTier(ready.level)}>Abholen</button>
        </div>; })()}
        <button className="btn btn-primary" onClick={onSeason}>Season Pass öffnen<CaretRight size={12} weight="bold" /></button>
      </section>}
    </>}
  </div>;
}
