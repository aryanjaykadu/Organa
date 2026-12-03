// Organa 3D body atlas: every named structure in BodyParts3D (1,600+ parts), merged per body
// system for speed, with per-part picking and colouring. Thyroid, parathyroids and female
// pelvic organs are not in the archive and are drawn schematically (and labelled as such).
import * as THREE from './lib/three.module.js';
import { OrbitControls } from './lib/OrbitControls.js';

export const LEVEL_COLORS = { low: 0x30D158, mid: 0xFF9F0A, high: 0xFF375F, na: 0x8E8E98 };
// system -> look. order = draw order for transparency.
export const SYSTEMS = {
  skeleton:     { label: 'Bones', color: 0xE9E1CF, opacity: 0.42, on: true },
  muscles:      { label: 'Muscles', color: 0xB4554F, opacity: 0.55, on: false },
  vessels:      { label: 'Blood vessels', color: 0xC23B48, opacity: 0.9, on: false },
  nerves:       { label: 'Nerves', color: 0xF2D16B, opacity: 0.95, on: false },
  brain:        { label: 'Brain', color: 0xD9B3C2, opacity: 0.9, on: true },
  heart:        { label: 'Heart & great vessels', color: 0xC4505C, opacity: 0.95, on: true },
  respiratory:  { label: 'Airways', color: 0xBFD3E6, opacity: 0.9, on: true },
  digestive:    { label: 'Digestive', color: 0xD6A189, opacity: 0.92, on: true },
  urinary:      { label: 'Urinary', color: 0xB86A55, opacity: 0.95, on: true },
  endocrine:    { label: 'Glands', color: 0xE3B25E, opacity: 0.95, on: true },
  reproductive: { label: 'Reproductive (male)', color: 0xD49595, opacity: 0.95, on: true },
  female:       { label: 'Reproductive (female, schematic)', color: 0xD9879E, opacity: 0.95, on: false },
  senses:       { label: 'Eyes & ears', color: 0xE6E6EE, opacity: 0.9, on: true },
  skin:         { label: 'Skin', on: true },
};
const TINT = [ // per-part base colours inside a system
  [/Hepatovenous|Caudate lobe of liver|^Spleen$/, 0x9A3F3F], [/Gallbladder|biliary|hepatic duct|Cystic duct/, 0x7FA36B],
  [/tooth/, 0xF4F1E6], [/kidney/, 0xA4524A], [/testis|epididymis/, 0xE3B7A8], [/^Prostate$/, 0xC98E7A],
  [/adrenal/, 0xE3B25E], [/Pituitary|Pineal/, 0xE8A0B8], [/thymus/, 0xD8C0A0], [/Thyroid gland|Parathyroid/, 0xC9876F],
  [/aorta|artery|arteries|Pulmonary trunk/, 0xD0414E], [/vein|vena cava|venous/, 0x4F6FCF], [/intervertebral disk|cartilage/, 0xA8C8D8],
];
const VIEWS = {
  torso: { target: [0, 1.17, 0.07], pos: [0, 1.22, 1.55] },
  full: { target: [0, 0.86, 0.06], pos: [0, 0.95, 3.7] },
  back: { target: [0, 1.17, 0.07], pos: [0, 1.22, -1.55] },
  head: { target: [0, 1.56, 0.06], pos: [0, 1.6, 0.75] },
  pelvis: { target: [0, 0.9, 0.08], pos: [0, 0.95, 1.05] },
};

export async function initBody({ host, labelsHost, reduced, onPick }) {
  const [man, buf] = await Promise.all([
    fetch('assets/body/parts.json').then(r => r.json()),
    fetch('assets/body/parts.bin').then(r => r.arrayBuffer()),
  ]);
  const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'high-performance' });
  const MAX_PR = Math.min(devicePixelRatio, 1.5); let pr = MAX_PR; renderer.setPixelRatio(pr);
  renderer.outputColorSpace = THREE.SRGBColorSpace; renderer.toneMapping = THREE.ACESFilmicToneMapping;
  host.appendChild(renderer.domElement);
  const scene = new THREE.Scene(), cam = new THREE.PerspectiveCamera(30, 1, 0.005, 20);
  scene.add(new THREE.HemisphereLight(0xeef2ff, 0x1a1014, 1.1));
  const key = new THREE.DirectionalLight(0xffffff, 2.0); key.position.set(-1.5, 2.5, 2.5); scene.add(key);
  const rim = new THREE.DirectionalLight(0x9ab8ff, 1.2); rim.position.set(1.5, 1.5, -2); scene.add(rim);

  // ---------------------------------------------------------------- parts
  const lo = man.min, hi = man.max, sc = [0, 1, 2].map(i => (hi[i] - lo[i]) / 65535);
  const parts = man.parts.map(p => ({ id: p.id, name: p.name, sys: p.sys, c: p.c, schematic: false, _p: p }));
  const addSchematic = (name, sys, geo) => { // geo already positioned
    geo.computeBoundingBox(); const c = geo.boundingBox.getCenter(new THREE.Vector3());
    parts.push({ id: parts.length, name, sys, c: c.toArray(), schematic: true, _g: geo });
  };
  const ellipsoid = (pos, s, seg = 20) => { const g = new THREE.SphereGeometry(1, seg, Math.round(seg * 0.7)); g.scale(...s); g.translate(...pos); return g; };
  // thyroid: two lobes + isthmus in front of the upper trachea; parathyroids behind the lobes
  for (const sx of [-1, 1]) addSchematic(`Thyroid gland – ${sx < 0 ? 'right' : 'left'} lobe (schematic)`, 'endocrine', ellipsoid([sx * 0.017, 1.338, 0.112], [0.011, 0.024, 0.009]));
  { const g = new THREE.CylinderGeometry(0.006, 0.006, 0.026, 12); g.rotateZ(Math.PI / 2); g.translate(0, 1.326, 0.118); addSchematic('Thyroid gland – isthmus (schematic)', 'endocrine', g); }
  for (const sx of [-1, 1]) for (const [dy, nm] of [[0.01, 'superior'], [-0.012, 'inferior']])
    addSchematic(`Parathyroid gland – ${sx < 0 ? 'right' : 'left'} ${nm} (schematic)`, 'endocrine', ellipsoid([sx * 0.02, 1.338 + dy, 0.101], [0.003, 0.004, 0.0025], 10));
  // female pelvic organs, placed relative to the bladder of this (male) model
  const bl = parts.find(p => p.name === 'Urinary bladder')?.c || [0, 0.93, 0.07];
  { const g = new THREE.SphereGeometry(1, 24, 16); g.scale(0.026, 0.038, 0.02); g.rotateX(-0.5); g.translate(bl[0], bl[1] + 0.035, bl[2] - 0.035); addSchematic('Uterus (schematic)', 'female', g); }
  for (const sx of [-1, 1]) addSchematic(`${sx < 0 ? 'Right' : 'Left'} ovary (schematic)`, 'female', ellipsoid([bl[0] + sx * 0.06, bl[1] + 0.05, bl[2] - 0.045], [0.0125, 0.008, 0.009], 14));

  // merge parts per system
  const groups = {}, sysMeshes = {}, pickables = [];
  for (const p of parts) (groups[p.sys] ||= []).push(p);
  const baseColor = p => { for (const [rx, c] of TINT) if (rx.test(p.name)) return c; return SYSTEMS[p.sys]?.color ?? 0x999999; };
  const skinMat = new THREE.ShaderMaterial({
    transparent: true, depthWrite: false, side: THREE.FrontSide,
    uniforms: { uColor: { value: new THREE.Color(0xBFD4FF) } },
    vertexShader: 'varying vec3 vN; varying vec3 vV; void main(){ vec4 mv = modelViewMatrix*vec4(position,1.); vN = normalize(normalMatrix*normal); vV = normalize(-mv.xyz); gl_Position = projectionMatrix*mv; }',
    fragmentShader: 'varying vec3 vN; varying vec3 vV; uniform vec3 uColor; void main(){ float f = pow(1.0 - abs(dot(vN, vV)), 2.6); gl_FragColor = vec4(uColor, 0.035 + 0.42*f); }',
  });
  let order = 0;
  for (const [sys, list] of Object.entries(groups)) {
    let nv = 0, ni = 0;
    for (const p of list) { if (p._g) { nv += p._g.attributes.position.count; ni += p._g.index.count; } else { nv += p._p.pos[1]; ni += p._p.idx[1]; } }
    const pos = new Float32Array(nv * 3), col = new Float32Array(nv * 3), idx = new Uint32Array(ni);
    let vo = 0, io = 0; const tmp = new THREE.Color();
    for (const p of list) {
      const v0 = vo, i0 = io;
      if (p._g) {
        pos.set(p._g.attributes.position.array, vo * 3);
        const src = p._g.index.array; for (let i = 0; i < src.length; i++) idx[io + i] = src[i] + vo;
        vo += p._g.attributes.position.count; io += src.length;
      } else {
        const q = new Uint16Array(buf, p._p.pos[0], p._p.pos[1] * 3);
        for (let i = 0; i < q.length; i++) pos[vo * 3 + i] = lo[i % 3] + q[i] * sc[i % 3];
        const src = new Uint16Array(buf, p._p.idx[0], p._p.idx[1]); for (let i = 0; i < src.length; i++) idx[io + i] = src[i] + vo;
        vo += p._p.pos[1]; io += src.length;
      }
      p.base = baseColor(p); tmp.setHex(p.base, THREE.SRGBColorSpace);
      for (let i = v0; i < vo; i++) col.set([tmp.r, tmp.g, tmp.b], i * 3);
      Object.assign(p, { v0, vn: vo - v0, f0: i0 / 3, fn: (io - i0) / 3 });
      delete p._g; delete p._p;
    }
    const g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.BufferAttribute(pos, 3)); g.setAttribute('color', new THREE.BufferAttribute(col, 3)); g.setIndex(new THREE.BufferAttribute(idx, 1));
    g.computeVertexNormals(); g.computeBoundingSphere();
    const st = SYSTEMS[sys] || { opacity: 0.9, on: true };
    const mat = sys === 'skin' ? skinMat : new THREE.MeshStandardMaterial({ vertexColors: true, roughness: 0.55, metalness: 0, transparent: st.opacity < 1, opacity: st.opacity, depthWrite: st.opacity > 0.6 });
    const m = new THREE.Mesh(g, mat); m.userData = { sys, list }; m.visible = st.on !== false;
    m.renderOrder = sys === 'skin' ? 100 : sys === 'skeleton' ? 50 : sys === 'muscles' ? 60 : order++;
    scene.add(m); sysMeshes[sys] = m; if (sys !== 'skin') pickables.push(m);
  }
  const partAtFace = (mesh, fi) => { const L = mesh.userData.list; let a = 0, b = L.length - 1; while (a < b) { const mid = (a + b + 1) >> 1; if (L[mid].f0 <= fi) a = mid; else b = mid - 1; } return L[a]; };

  // ---------------------------------------------------------------- colouring
  const colorMap = new Map(); let highlight = new Set();
  const paint = p => {
    const m = sysMeshes[p.sys], attr = m.geometry.attributes.color, c = new THREE.Color();
    c.setHex(colorMap.get(p.id) ?? p.base, THREE.SRGBColorSpace);
    if (highlight.has(p.id)) c.lerp(new THREE.Color(0x64D2FF), 0.55);
    for (let i = p.v0; i < p.v0 + p.vn; i++) attr.array.set([c.r, c.g, c.b], i * 3);
    attr.needsUpdate = true;
  };

  // ---------------------------------------------------------------- camera & controls
  const controls = new OrbitControls(cam, renderer.domElement);
  Object.assign(controls, { enableDamping: true, dampingFactor: 0.08, enablePan: true, screenSpacePanning: true, minDistance: 0.08, maxDistance: 6, rotateSpeed: 0.8 });
  let goal = null, tgt = null;
  const flyTo = (target, position, instant) => {
    goal = new THREE.Vector3(...position); tgt = new THREE.Vector3(...target);
    if (instant) { cam.position.copy(goal); controls.target.copy(tgt); goal = tgt = null; }
  };
  const setView = (k, instant) => flyTo(VIEWS[k].target, VIEWS[k].pos, instant);
  setView('torso', true);
  controls.addEventListener('start', () => { goal = tgt = null; });

  let W = 1, H = 1;
  const fit = () => {
    W = host.clientWidth || 1; H = host.clientHeight || 1; renderer.setSize(W, H, false); cam.aspect = W / H;
    cam.fov = cam.aspect < 0.9 ? Math.min(62, 2 * Math.atan(Math.tan(15 * Math.PI / 180) * 0.9 / cam.aspect) * 180 / Math.PI) : 30; // keep width in frame on phones
    cam.updateProjectionMatrix();
  };
  new ResizeObserver(fit).observe(host); fit();

  // ---------------------------------------------------------------- picking
  const ray = new THREE.Raycaster(), ndc = new THREE.Vector2(); let down = null;
  renderer.domElement.addEventListener('pointerdown', e => { down = [e.clientX, e.clientY]; });
  renderer.domElement.addEventListener('pointerup', e => {
    if (!down || Math.hypot(e.clientX - down[0], e.clientY - down[1]) > 5) return;
    const r = renderer.domElement.getBoundingClientRect();
    ndc.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    ray.setFromCamera(ndc, cam);
    const hit = ray.intersectObjects(pickables.filter(m => m.visible), false)[0];
    onPick(hit ? partAtFace(hit.object, hit.faceIndex) : null);
  });

  // ---------------------------------------------------------------- labels
  const labels = new Map(); // key -> {el, pos}
  let onScreen = true, ema = 1 / 60, frames = 0, lastTune = 0;
  new IntersectionObserver(([e]) => { onScreen = e.isIntersecting; }).observe(host);
  const clock = new THREE.Clock();
  renderer.setAnimationLoop(() => {
    const dt = Math.min(0.1, clock.getDelta());
    if (!onScreen || host.offsetParent === null || document.hidden) return;
    ema += (dt - ema) * 0.05; frames++;
    const now = performance.now();
    if (frames > 90 && now - lastTune > 2500) { // adaptive resolution
      const next = ema > 1 / 45 ? Math.max(0.75, pr - 0.25) : ema < 1 / 57 ? Math.min(MAX_PR, pr + 0.25) : pr;
      if (next !== pr) { pr = next; renderer.setPixelRatio(pr); renderer.setSize(W, H, false); }
      lastTune = now;
    }
    const k = reduced ? 1 : 0.12;
    if (tgt) { controls.target.lerp(tgt, k); if (controls.target.distanceTo(tgt) < 0.001) tgt = null; }
    if (goal) { cam.position.lerp(goal, k); if (cam.position.distanceTo(goal) < 0.002) goal = null; }
    controls.update();
    // labels: project, hide behind camera, then nudge overlapping ones apart
    const placed = [];
    for (const L of labels.values()) {
      const p = L.pos.clone().project(cam);
      if (p.z > 1) { L.el.style.visibility = 'hidden'; continue; }
      L.el.style.visibility = '';
      placed.push({ L, x: (p.x * 0.5 + 0.5) * W + 12, y: (-p.y * 0.5 + 0.5) * H - 12, w: L.el.offsetWidth || 90 });
    }
    placed.sort((a, b) => a.y - b.y);
    for (let i = 1; i < placed.length; i++) for (let j = 0; j < i; j++) {
      const a = placed[j], b = placed[i];
      if (Math.abs(a.x - b.x) < Math.max(a.w, b.w) && b.y - a.y < 26) b.y = a.y + 26;
    }
    for (const P of placed) P.L.el.style.transform = `translate(${P.x}px,${P.y}px)`;
    renderer.render(scene, cam);
  });

  const centerOf = ids => {
    const b = new THREE.Box3();
    for (const id of ids) { const p = parts[id], m = sysMeshes[p.sys], a = m.geometry.attributes.position.array, v = new THREE.Vector3();
      for (let i = p.v0; i < p.v0 + p.vn; i += Math.max(1, Math.floor(p.vn / 60))) b.expandByPoint(v.fromArray(a, i * 3)); }
    return b;
  };

  return {
    parts,
    systems: Object.keys(sysMeshes),
    // colours: Map partId -> hex (others revert to anatomical colour)
    setColors(map) {
      const prev = [...colorMap.keys()]; colorMap.clear(); for (const [id, c] of map) colorMap.set(id, c);
      new Set([...prev, ...map.keys()]).forEach(id => paint(parts[id]));
    },
    setLabels(list) { // [{key, text, level, ids}]
      const keep = new Set(list.map(l => l.key));
      for (const [k, L] of labels) if (!keep.has(k)) { L.el.remove(); labels.delete(k); }
      for (const l of list) {
        let L = labels.get(l.key);
        if (!L) { const el = document.createElement('div'); el.className = 'olabel'; labelsHost.appendChild(el); L = { el }; labels.set(l.key, L); }
        L.el.textContent = l.text; L.el.dataset.level = l.level;
        if (!L.pos || L.ids !== l.ids.length) { L.pos = l.pos ? new THREE.Vector3(...l.pos) : centerOf(l.ids).getCenter(new THREE.Vector3()); L.ids = l.ids.length; }
      }
    },
    highlight(ids, focus) {
      const prev = highlight; highlight = new Set(ids || []);
      new Set([...prev, ...highlight]).forEach(id => paint(parts[id]));
      if (focus && ids && ids.length) {
        const b = centerOf(ids), c = b.getCenter(new THREE.Vector3()), size = b.getSize(new THREE.Vector3()).length();
        const dir = cam.position.clone().sub(controls.target).normalize();
        if (Math.abs(dir.y) > 0.9) dir.set(0, 0.1, 1).normalize();
        flyTo(c.toArray(), c.clone().add(dir.multiplyScalar(Math.max(0.22, Math.min(3.5, size * 2.2)))).toArray());
      }
    },
    view(k) { setView(k); },
    layer(sys, on) { if (sysMeshes[sys]) sysMeshes[sys].visible = on; },
    isOn(sys) { return !!sysMeshes[sys]?.visible; },
  };
}
