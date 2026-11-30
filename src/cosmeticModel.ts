import * as THREE from 'three';
import type { CosmeticSlot } from './api';

// The mod's cosmetic models (Blockbench "Java Block/Item" JSON) and their textures, shared with the
// launcher so the wardrobe shows exactly what is worn in game.
type Face = { uv?: number[]; texture?: string; rotation?: number };
type Element = { from: number[]; to: number[]; rotation?: { angle: number; axis: 'x' | 'y' | 'z'; origin: number[] }; faces: Record<string, Face> };
type BlockModel = { textures: Record<string, string>; elements: Element[]; display?: { head?: { translation?: number[]; rotation?: number[]; scale?: number[] } } };

const MODELS = import.meta.glob<BlockModel>('../client-mod/src/main/resources/assets/savira/cosmetics/*.json', { eager: true, import: 'default' });
const TEXTURES = import.meta.glob<string>('../client-mod/src/main/resources/assets/savira/textures/cosmetics/*.png', { eager: true, query: '?url', import: 'default' });
const byName = (files: Record<string, unknown>, name: string) => Object.entries(files).find(([path]) => path.endsWith(`/${name}`))?.[1];

export const hasModel = (id: string) => Boolean(byName(MODELS, `${id}.json`));

const loader = new THREE.TextureLoader();
const textureCache = new Map<string, THREE.Texture>();
function texture(name: string) {
  let t = textureCache.get(name);
  if (!t) {
    const url = byName(TEXTURES, `${name}.png`) as string | undefined;
    t = url ? loader.load(url) : new THREE.Texture();
    t.magFilter = THREE.NearestFilter; t.minFilter = THREE.NearestFilter; t.colorSpace = THREE.SRGBColorSpace;
    textureCache.set(name, t);
  }
  return t;
}

/** The model in its own pixel space (block model, y up), plus its bounds and head display. */
function build(id: string) {
  const model = byName(MODELS, `${id}.json`) as BlockModel | undefined;
  const group = new THREE.Group();
  const min = new THREE.Vector3(Infinity, Infinity, Infinity), max = new THREE.Vector3(-Infinity, -Infinity, -Infinity);
  if (!model) return { group, min, max, head: undefined };
  const perTexture = new Map<string, { pos: number[]; uv: number[]; idx: number[] }>();
  for (const el of model.elements) {
    const [x1, y1, z1] = el.from, [x2, y2, z2] = el.to;
    for (const [face, f] of Object.entries(el.faces)) {
      if (!f.uv) continue;
      const ref = (f.texture || '#0').replace('#', ''), path = model.textures[ref];
      if (!path) continue;
      const [u1, v1, u2, v2] = f.uv.map(n => n / 16);
      if (u1 === u2 || v1 === v2) continue;
      // Corners top-left, bottom-left, bottom-right, top-right as seen from outside (as in the mod).
      const c: Record<string, number[][]> = {
        north: [[x2, y2, z1], [x2, y1, z1], [x1, y1, z1], [x1, y2, z1]],
        south: [[x1, y2, z2], [x1, y1, z2], [x2, y1, z2], [x2, y2, z2]],
        east: [[x2, y2, z2], [x2, y1, z2], [x2, y1, z1], [x2, y2, z1]],
        west: [[x1, y2, z1], [x1, y1, z1], [x1, y1, z2], [x1, y2, z2]],
        up: [[x1, y2, z1], [x1, y2, z2], [x2, y2, z2], [x2, y2, z1]],
        down: [[x1, y1, z2], [x1, y1, z1], [x2, y1, z1], [x2, y1, z2]],
      };
      const corners = c[face]?.map(p => new THREE.Vector3(p[0], p[1], p[2]));
      if (!corners) continue;
      if (el.rotation) {
        const o = new THREE.Vector3(...el.rotation.origin), axis = new THREE.Vector3(el.rotation.axis === 'x' ? 1 : 0, el.rotation.axis === 'y' ? 1 : 0, el.rotation.axis === 'z' ? 1 : 0);
        for (const v of corners) v.sub(o).applyAxisAngle(axis, THREE.MathUtils.degToRad(el.rotation.angle)).add(o);
      }
      let tex = [[u1, v1], [u1, v2], [u2, v2], [u2, v1]];
      const shift = ((f.rotation || 0) / 90) & 3;
      tex = tex.map((_, i) => tex[(i + shift) & 3]);
      const name = path.slice(path.lastIndexOf('/') + 1);
      const bucket = perTexture.get(name) ?? { pos: [], uv: [], idx: [] };
      perTexture.set(name, bucket);
      const base = bucket.pos.length / 3;
      corners.forEach((v, i) => { bucket.pos.push(v.x, v.y, v.z); bucket.uv.push(tex[i][0], 1 - tex[i][1]); min.min(v); max.max(v); });
      bucket.idx.push(base, base + 1, base + 2, base, base + 2, base + 3);
    }
  }
  for (const [name, b] of perTexture) {
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.Float32BufferAttribute(b.pos, 3));
    geo.setAttribute('uv', new THREE.Float32BufferAttribute(b.uv, 2));
    geo.setIndex(b.idx);
    geo.computeVertexNormals();
    group.add(new THREE.Mesh(geo, new THREE.MeshStandardMaterial({ map: texture(name), transparent: true, alphaTest: .1, side: THREE.DoubleSide })));
  }
  return { group, min, max, head: model.display?.head };
}

const m4 = () => new THREE.Matrix4();
const T = (x: number, y: number, z: number) => m4().makeTranslation(x, y, z);
const S = (x: number, y: number, z: number) => m4().makeScale(x, y, z);
const R = (axis: 'x' | 'y' | 'z', deg: number) => { const r = THREE.MathUtils.degToRad(deg); return axis === 'x' ? m4().makeRotationX(r) : axis === 'y' ? m4().makeRotationY(r) : m4().makeRotationZ(r); };
const chain = (...ms: THREE.Matrix4[]) => ms.reduce((a, b) => a.multiply(b), m4());

/**
 * The cosmetic placed like the mod places it, for skinview3d: "back" in the body part (group at
 * the body's middle), "hat" in the head part (pivot at the neck). skinview3d is y up with the
 * front at +z; Minecraft's model space is y down with the front at -z: a half turn around x.
 */
export function cosmeticObject(id: string, slot: CosmeticSlot) {
  const { group, min, max, head } = build(id);
  const toThree = chain(R('x', 180), S(16, 16, 16));
  let mc: THREE.Matrix4;
  if (slot === 'back') {
    mc = chain(T(0, .30, .16), S(1 / 16, 1 / 16, 1 / 16), R('z', 180), S(1.05, 1.05, 1.05), T(-(min.x + max.x) / 2, -(min.y + max.y) / 2, -min.z));
    group.matrix.copy(chain(T(0, 6, 0), toThree, mc));
  } else {
    const t = head?.translation ?? [0, 0, 0], r = head?.rotation ?? [0, 0, 0], s = head?.scale ?? [1, 1, 1];
    mc = chain(T(0, -.25, 0), R('y', 180), S(.625, -.625, -.625), T(t[0] / 16, t[1] / 16, t[2] / 16), R('x', r[0]), R('y', r[1]), R('z', r[2]), S(s[0], s[1], s[2]), T(-.5, -.5, -.5), S(1 / 16, 1 / 16, 1 / 16));
    group.matrix.copy(chain(toThree, mc));
  }
  group.matrixAutoUpdate = false;
  group.name = `cosmetic:${slot}`;
  return group;
}

/** A still picture of the model for cards, rendered once and cached. */
const thumbs = new Map<string, string>();
let renderer: THREE.WebGLRenderer | null = null;
export function thumbnail(id: string): Promise<string> {
  const cached = thumbs.get(id);
  if (cached) return Promise.resolve(cached);
  const { group, min, max } = build(id);
  if (!group.children.length) return Promise.resolve('');
  // Wait until the textures are decoded, then draw.
  const maps = group.children.map(m => ((m as THREE.Mesh).material as THREE.MeshStandardMaterial).map).filter(Boolean) as THREE.Texture[];
  const ready = Promise.all(maps.map(t => t.image ? Promise.resolve() : new Promise<void>(res => { const iv = setInterval(() => { if (t.image) { clearInterval(iv); res(); } }, 30); setTimeout(() => { clearInterval(iv); res(); }, 3000); })));
  return ready.then(() => {
    renderer ??= new THREE.WebGLRenderer({ alpha: true, antialias: true, preserveDrawingBuffer: true });
    renderer.setSize(200, 200);
    renderer.outputColorSpace = THREE.SRGBColorSpace;
    const scene = new THREE.Scene();
    scene.add(new THREE.AmbientLight(0xffffff, 2.2));
    const sun = new THREE.DirectionalLight(0xffffff, 1.2); sun.position.set(3, 5, 6); scene.add(sun);
    const center = min.clone().add(max).multiplyScalar(.5), size = Math.max(max.x - min.x, max.y - min.y, max.z - min.z) || 1;
    group.position.sub(center);
    const pivot = new THREE.Group(); pivot.add(group); pivot.rotation.set(.32, Math.PI + .45, 0); scene.add(pivot);
    const camera = new THREE.PerspectiveCamera(30, 1, .1, 1000);
    camera.position.set(0, 0, size * 2.3); camera.lookAt(0, 0, 0);
    renderer.render(scene, camera);
    const url = renderer.domElement.toDataURL('image/png');
    thumbs.set(id, url);
    return url;
  });
}
