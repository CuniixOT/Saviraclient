import { ArrowClockwise, ArrowCounterClockwise, Crosshair, Pause, Play } from '@phosphor-icons/react';
import { useEffect, useRef, useState } from 'react';
import type { SkinViewer } from 'skinview3d';
import { cosmeticsApi, unwrap, type Cosmetics, type CosmeticItem, type CosmeticSlot, type Season, type State } from './api';
import { cosmeticObject, hasModel, thumbnail } from './cosmeticModel';
import { RARITY } from './season';

// Wings and hats from the Savira shop: the same models and catalog as in game. Clicking a card
// tries it on in the preview; owned items can be put on, others bought with coins.
type Cat = { id: 'all' | CosmeticSlot | 'owned'; label: string; title: string; d: string };
const CATS: Cat[] = [
  { id: 'all', label: 'Alle', title: 'Alle Cosmetics', d: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z' },
  { id: 'back', label: 'Flügel', title: 'Flügel & Rücken', d: 'M6 8a6 6 0 0 1 12 0v12H6zM9 4V3h6v1M9 13h6v4H9z' },
  { id: 'hat', label: 'Hüte', title: 'Hüte & Helme', d: 'M3 8l4 4 5-7 5 7 4-4-2 11H5z' },
  { id: 'owned', label: 'Meine Items', title: 'Meine Items', d: 'M5 12l5 5 9-10' },
];
const SLOT_LABEL: Record<CosmeticSlot, string> = { back: 'Flügel', hat: 'Hut' };
const fmt = (n: number) => n.toLocaleString('de-DE');
type Wear = Partial<Record<CosmeticSlot, string>>;

function Thumb({ id }: { id: string }) {
  const [src, setSrc] = useState('');
  useEffect(() => { let on = true; void thumbnail(id).then(url => { if (on) setSrc(url); }); return () => { on = false; }; }, [id]);
  return src ? <img className="cos-card-model" src={src} alt="" draggable={false} /> : <span className="cos-card-model" />;
}

const REST_YAW = -0.45;
/**
 * The account's skin in 3D, without a name tag. Drag turns it in every direction (also from above
 * and below), the wheel zooms; the buttons turn it, let it spin on its own or reset the view.
 */
function Preview3D({ skin, cape, wear }: { skin: string | null; cape: string | null; wear: Wear }) {
  const wrapRef = useRef<HTMLDivElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const viewerRef = useRef<SkinViewer | null>(null);
  const [auto, setAuto] = useState(false);
  const [angle, setAngle] = useState(0);

  useEffect(() => {
    const wrap = wrapRef.current, canvas = canvasRef.current;
    if (!wrap || !canvas) return;
    let disposed = false, observer: ResizeObserver | undefined, frame = 0;
    void import('skinview3d').then(({ SkinViewer, IdleAnimation }) => {
      if (disposed) return;
      const viewer = new SkinViewer({ canvas, width: wrap.clientWidth || 340, height: wrap.clientHeight || 420, skin: skin || './default-skin.png', zoom: .78, fov: 40 });
      viewerRef.current = viewer;
      viewer.background = null;
      viewer.globalLight.intensity = 2.6;
      viewer.cameraLight.intensity = .6;
      viewer.controls.enableRotate = true;
      viewer.controls.enablePan = false;
      viewer.controls.enableZoom = true;
      viewer.controls.minDistance = 30;
      viewer.controls.maxDistance = 90;
      viewer.controls.rotateSpeed = .8;
      viewer.controls.enableDamping = true;
      viewer.controls.dampingFactor = .12;
      viewer.controls.saveState();
      viewer.playerWrapper.rotation.y = REST_YAW;
      viewer.animation = new IdleAnimation();
      if (cape) void viewer.loadCape(cape);
      observer = new ResizeObserver(() => viewer.setSize(wrap.clientWidth, wrap.clientHeight));
      observer.observe(wrap);
      // The angle label follows the camera and the figure's own turn.
      const tick = () => {
        const azimuth = viewer.controls.getAzimuthalAngle() - viewer.playerWrapper.rotation.y;
        setAngle(Math.round((((azimuth * 180) / Math.PI) % 360 + 360) % 360));
        frame = requestAnimationFrame(tick);
      };
      frame = requestAnimationFrame(tick);
    });
    return () => { disposed = true; cancelAnimationFrame(frame); observer?.disconnect(); viewerRef.current?.dispose(); viewerRef.current = null; };
    // The viewer is built once; skin and cape changes load into it below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  useEffect(() => { void viewerRef.current?.loadSkin(skin || './default-skin.png'); }, [skin]);
  useEffect(() => { const viewer = viewerRef.current; if (!viewer) return; if (cape) void viewer.loadCape(cape); else viewer.resetCape(); }, [cape]);
  useEffect(() => { const viewer = viewerRef.current; if (viewer) { viewer.autoRotate = auto; viewer.autoRotateSpeed = 1.2; } }, [auto]);
  // Cosmetics on the figure: wings in the body part, hats in the head part, like in game.
  const [ready, setReady] = useState(false);
  useEffect(() => { const t = setInterval(() => { if (viewerRef.current) { setReady(true); clearInterval(t); } }, 100); return () => clearInterval(t); }, []);
  useEffect(() => {
    const viewer = viewerRef.current;
    if (!viewer) return;
    const parts = { back: viewer.playerObject.skin.body, hat: viewer.playerObject.skin.head } as const;
    for (const part of Object.values(parts)) for (const child of [...part.children]) if (child.name.startsWith('cosmetic:')) part.remove(child);
    for (const slot of ['back', 'hat'] as const) { const id = wear[slot]; if (id && hasModel(id)) parts[slot].add(cosmeticObject(id, slot)); }
    // A cape and wings share the back: the cape goes while wings are shown.
    viewer.playerObject.cape.visible = !wear.back;
  }, [wear.back, wear.hat, ready]);

  const turn = (by: number) => { const viewer = viewerRef.current; if (viewer) viewer.playerWrapper.rotation.y += by; };
  const reset = () => { const viewer = viewerRef.current; if (!viewer) return; setAuto(false); viewer.controls.reset(); viewer.playerWrapper.rotation.y = REST_YAW; };

  return <>
    <div className="cos-stage" ref={wrapRef}>
      <div className="cs-dots" aria-hidden="true" />
      <canvas ref={canvasRef} aria-label="3D-Vorschau deines Skins. Mit der Maus ziehen zum Drehen, Mausrad zum Zoomen." />
      <span className="mono cos-hint"><ArrowCounterClockwise size={11} weight="bold" />Ziehen zum Drehen</span>
      <span className="mono cos-angle">{auto ? '360° · Auto' : `${angle}°`}</span>
    </div>
    <div className="cos-controls">
      <button className="cos-round" aria-label="Nach links drehen" onClick={() => turn(-Math.PI / 4)}><ArrowCounterClockwise size={14} /></button>
      <button className={`cos-auto ${auto ? 'on' : ''}`} aria-pressed={auto} onClick={() => setAuto(v => !v)}>{auto ? <><Pause size={13} weight="fill" />Drehung stoppen</> : <><Play size={13} weight="fill" />Automatisch drehen</>}</button>
      <button className="cos-round" aria-label="Nach rechts drehen" onClick={() => turn(Math.PI / 4)}><ArrowClockwise size={14} /></button>
      <button className="cos-round" aria-label="Ansicht zurücksetzen" onClick={reset}><Crosshair size={14} /></button>
    </div>
  </>;
}

/** Garderobe › Cosmetics: categories, the 3D preview with what is tried on, and the shop's items. */
export function CosmeticsView({ state }: { state: State; season: Season | null }) {
  const [cat, setCat] = useState<Cat['id']>('all');
  const [data, setData] = useState<Cosmetics | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [tryOn, setTryOn] = useState<Wear | null>(null);
  const signedIn = Boolean(state.account);
  useEffect(() => {
    if (!signedIn) return;
    unwrap(cosmeticsApi.state()).then(next => { setData(next); setError(''); }).catch(e => setError(e.message));
  }, [signedIn, state.account?.uuid]);

  const items = data?.items ?? [];
  const owned = new Set(data?.owned ?? []);
  const shown = items.filter(c => cat === 'all' || (cat === 'owned' ? owned.has(c.id) : c.slot === cat));
  const current = CATS.find(c => c.id === cat) ?? CATS[0];
  const name = state.account?.name || 'Steve';
  const worn: Wear = data?.equipped ?? {};
  const wear: Wear = tryOn ?? worn;
  const count = (id: Cat['id']) => id === 'all' ? items.length : id === 'owned' ? owned.size : items.filter(x => x.slot === id).length;

  const run = (work: Promise<{ ok: true; data: Cosmetics } | { ok: false; error: string }>, after?: () => void) => {
    setBusy(true);
    unwrap(work).then(next => { setData(next); setError(''); after?.(); }).catch(e => setError(e.message)).finally(() => setBusy(false));
  };
  const toggleTry = (item: CosmeticItem) => setTryOn(prev => {
    const base = { ...(prev ?? worn) };
    if (base[item.slot] === item.id) delete base[item.slot]; else base[item.slot] = item.id;
    return base;
  });
  const buy = (item: CosmeticItem) => {
    if (!data) return;
    if (item.price > data.coins) { setError(`Dir fehlen ${fmt(item.price - data.coins)} Coins für ${item.name}.`); return; }
    if (!confirm(`${item.name} für ${fmt(item.price)} Coins kaufen?`)) return;
    run(cosmeticsApi.buy(item.id));
  };
  const equip = (item: CosmeticItem, on: boolean) => run(cosmeticsApi.equip(item.slot, on ? item.id : null), () => setTryOn(null));

  return <div className="cos-layout">
    <nav className="cos-cats glass" aria-label="Kategorien">
      {CATS.map(c => <button key={c.id} className={c.id === cat ? 'active' : ''} aria-pressed={c.id === cat} onClick={() => setCat(c.id)}>
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={c.d} /></svg>
        {c.label}<small className="mono">{count(c.id)}</small>
      </button>)}
    </nav>

    <section className="cos-preview glass" aria-label="3D-Vorschau">
      <div className="cos-preview-head">
        <span><b>{name}</b><small className="mono">{tryOn ? 'Anprobe' : 'So siehst du im Spiel aus'}</small></span>
        <span className="mono cos-slots"><i />{Object.values(worn).filter(Boolean).length} angelegt</span>
      </div>
      <Preview3D skin={state.account?.skin || null} cape={state.cape ?? null} wear={wear} />
      {tryOn
        ? <div className="cos-try"><button className="cos-card-btn ghost" onClick={() => setTryOn(null)}>Anprobe beenden</button></div>
        : <p className="cos-note">Klick ein Item an, um es anzuprobieren. Angelegt sehen es im Spiel alle Savira-Spieler.</p>}
    </section>

    <div className="cos-list">
      <div className="cos-list-head">
        <span><b>{current.title}</b><small className="mono">{shown.length} Einträge</small></span>
        {data && <span className="mono cos-coins"><i className="cos-coin" />{fmt(data.coins)} Coins</span>}
      </div>
      {error && <p className="cos-error" role="alert">{error}</p>}
      {!signedIn && <p className="cos-note">Melde dich mit Microsoft an, um Cosmetics zu kaufen und anzulegen.</p>}
      {signedIn && !data && !error && <p className="cos-note">Shop wird geladen …</p>}
      <div className="cos-grid-scroll">
        <div className="cos-grid">{shown.map(item => {
          const r = RARITY[item.rarity];
          const have = owned.has(item.id), on = worn[item.slot] === item.id, trying = wear[item.slot] === item.id;
          return <article key={item.id} className={`cos-card ${trying ? 'trying' : ''}`}>
            <button className="cos-card-art" style={{ background: `radial-gradient(closest-side, ${r.soft}, rgba(0,0,0,0)), #121316` }} onClick={() => toggleTry(item)} aria-pressed={trying} aria-label={`${item.name} anprobieren`}>
              <span className="cos-card-line" style={{ background: r.col }} />
              <Thumb id={item.id} />
              <span className="mono cos-card-rar" style={{ color: r.col }}>{r.label}</span>
              {on ? <span className="mono cos-card-owned">Angelegt</span> : have && <span className="mono cos-card-owned">Im Besitz</span>}
            </button>
            <div className="cos-card-copy"><b>{item.name}</b><small className="mono">{SLOT_LABEL[item.slot]}</small></div>
            {have
              ? <button className={`cos-card-btn ${on ? 'ghost' : 'primary'}`} disabled={busy} onClick={() => equip(item, !on)}>{on ? 'Ablegen' : 'Anlegen'}</button>
              : <button className="cos-card-btn primary" disabled={busy} onClick={() => buy(item)}><i className="cos-coin" />{fmt(item.price)} Coins</button>}
          </article>;
        })}</div>
      </div>
    </div>
  </div>;
}
