import React from "react";
import { AbsoluteFill, Audio, staticFile, useCurrentFrame, useVideoConfig } from "remotion";
import { E, clamp, inv, lerp, spring, wobble } from "./lib/anim";
import { em, useFontsReady } from "./lib/measure";
import { CARDS, CardGeom, DURATION_LABEL, GROCERY_SLOT, Layout, META, QUESTION, STATUS, TITLE, VOICE_DUR, WORDMARK, WORDS, W_CAP, W_CARD, W_META, W_MSG, W_SPEECH, W_SUM, W_TITLE, buildLayout, cardGeom, lerpSpec, scaleSpec } from "./layout";
import { FONT, FPS, Format, ICON, MARK, Mode, Pal, RGB, SIZE, SWATCHES, SWEEP_TO, WORLDS, mix, mixPal, rgba } from "./theme";
import TL from "./timeline.json";

export type FilmProps = { format: Format; mode: Mode; withAudio: boolean; skip?: number };

const T = TL.t;
const V = TL.voice.offset;
const SH = 0.5 / FPS; // 180° shutter

// Material icons (24-unit viewport)
const CLOUD = "M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96z";
const AIRPLANE = "M21 16v-2l-8-5V3.5c0-.83-.67-1.5-1.5-1.5S10 2.67 10 3.5V9l-8 5v2l8-2.5V19l-2 1.5V22l3.5-1 3.5 1v-1.5L13 19v-5.5l8 2.5z";

// word order within its kind (fillers fall one after another, helpers fade in turn)
const ORDER: number[] = [];
{
  const n: Record<string, number> = {};
  WORDS.forEach((w, i) => (ORDER[i] = n[w.kind] = (n[w.kind] ?? -1) + 1));
}

// ------------------------------------------------------------------ colour worlds
// "In your colors": each sweep starts at the swatch that was tapped and spreads as one wide
// soft radial front (no hard disc edge) until every pixel has reached the new world.
const BAND = 180;
type Origin = { x: number; y: number; rMax: number };
const palAt = (t: number, mode: Mode, x: number, y: number, O: Origin[]): Pal => {
  const W = WORLDS[mode];
  let p = W[0];
  for (let k = 0; k < 4; k++) {
    if (t < T.sweeps[k]) break;
    const o = O[k];
    const r = lerp(-BAND, o.rMax + BAND, E.soft(inv(t, T.sweeps[k], T.sweeps[k] + T.sweepDurs[k])));
    p = mixPal(p, W[(k + 1) % 4], E.inOut(clamp((r - Math.hypot(x - o.x, y - o.y)) / BAND + 0.5)));
  }
  return p;
};

// ------------------------------------------------------------------ timing helpers
const kCards = (t: number) => E.inOut(inv(t, T.toCards, T.toCards + 0.7));
const kLift = (t: number) => 1 + 0.035 * E.out(inv(t, T.match, T.match + 0.45));
const kHit = (t: number) => E.out(inv(t, T.match, T.match + 0.4));
const kChat = (t: number) => E.inOut(inv(t, T.toChat, T.toChat + 0.6)); // card → context chip
const kSel = (t: number) => E.inOut(inv(t, T.toggle, T.toggle + 0.32)); // Cloud → Offline
const kCollapse = (t: number) => E.inOut(inv(t, T.toIcon, T.toIcon + 0.85));
const kTint = (t: number) => E.inOut(inv(t, T.toIcon, T.toIcon + 0.55));
const kToBars = (t: number) => E.inOut(inv(t, T.toIcon + 0.08, T.toIcon + 0.38)); // copy fades, shapes turn cream
const kToMark = (t: number) => E.inOut(inv(t, T.toIcon + 0.25, T.toIcon + 0.9)); // shapes → icon marks
const kEnd = (t: number) => E.inOut(inv(t, T.endMove, T.endMove + 0.75));

/** The Groceries card: the big hero note, then its slot at the top of the list. */
const gSpecAt = (L: Layout, t: number) => {
  const u = Math.min(t, T.toChat);
  return scaleSpec(lerpSpec(L.note, L.slot(GROCERY_SLOT), kCards(u)), kLift(u));
};
const iconAt = (L: Layout, t: number) => {
  const k = kEnd(t);
  return { cx: lerp(L.icon.cx, L.endIcon.cx, k), cy: lerp(L.icon.cy, L.endIcon.cy, k), s: lerp(L.icon.s, L.endIcon.s, k) };
};
const discPulse = (t: number) =>
  1 + 0.045 * Math.sin(Math.PI * clamp(inv(t, T.ringEnd - 0.04, T.ringEnd + 0.36))) + 0.035 * Math.sin(Math.PI * clamp(inv(t, T.snap - 0.04, T.snap + 0.4)));
type MarkFrame = { ic: { cx: number; cy: number; s: number }; R: number; u: number; x: (v: number) => number; y: (v: number) => number };
/** Mark coordinates (72-unit viewport) → frame pixels at time t. */
const markAt = (L: Layout, t: number): MarkFrame => {
  const ic = iconAt(L, t);
  const R = ICON.outer * ic.s * discPulse(t);
  const u = (2 * R) / 72;
  return { ic, R, u, x: (v: number) => ic.cx + (v - 36) * u, y: (v: number) => ic.cy + (v - 36) * u };
};

// ------------------------------------------------------------------ small drawing helpers
type Span = { text: string; accent?: boolean };
const Txt: React.FC<{ x: number; y: number; size: number; weight: number; fill: string; anchor?: "start" | "middle"; opacity?: number; children: React.ReactNode; rotate?: number }> = ({ x, y, size, weight, fill, anchor = "start", opacity = 1, children, rotate = 0 }) =>
  opacity <= 0.002 ? null : (
    <text
      x={0}
      y={0}
      transform={`translate(${x.toFixed(2)} ${y.toFixed(2)}) rotate(${(rotate + 0.03).toFixed(3)})`}
      fontFamily={FONT}
      fontSize={size}
      fontWeight={weight}
      fill={fill}
      opacity={clamp(opacity)}
      textAnchor={anchor}
      textRendering="geometricPrecision"
      style={{ fontKerning: "normal", letterSpacing: `${(-0.012 * size).toFixed(2)}px` }}
    >
      {children}
    </text>
  );

const Capsule: React.FC<{ x: number; y: number; w: number; h: number; fill: string; opacity?: number; r?: number }> = ({ x, y, w, h, fill, opacity = 1, r }) =>
  opacity <= 0.002 || w <= 0 || h <= 0 ? null : <rect x={x} y={y} width={w} height={h} rx={Math.min(r ?? Infinity, w / 2, h / 2)} fill={fill} opacity={clamp(opacity)} />;

const triPath = (cx: number, cy: number, d: number) => {
  const a = d * 0.17;
  return `M${cx - a * 0.75},${cy - a}L${cx - a * 0.75},${cy + a}L${cx + a * 1.05},${cy}Z`;
};

/** Round play button (surfaceContainerHighest disc, primary triangle) as on the app's cards. */
const PlayButton: React.FC<{ cx: number; cy: number; d: number; P: Pal; opacity?: number }> = ({ cx, cy, d, P, opacity = 1 }) =>
  opacity <= 0.002 || d <= 0 ? null : (
    <g opacity={clamp(opacity)}>
      <circle cx={cx} cy={cy} r={d / 2} fill={rgba(P.high)} />
      <path d={triPath(cx, cy, d)} fill={rgba(P.ring)} stroke={rgba(P.ring)} strokeWidth={d * 0.06} strokeLinejoin="round" />
    </g>
  );

/** The icon's microphone (capsule + cradle), centred in a circle of diameter d. */
const MicGlyph: React.FC<{ cx: number; cy: number; d: number; fill: string; opacity?: number }> = ({ cx, cy, d, fill, opacity = 1 }) => {
  if (opacity <= 0.002) return null;
  const s = (0.56 * d) / 27.5;
  return (
    <g opacity={clamp(opacity)} transform={`translate(${cx.toFixed(2)} ${cy.toFixed(2)}) scale(${s.toFixed(4)}) translate(-21.75 -25.25)`}>
      <path d={MARK.capsule} fill={fill} />
      <path d={MARK.cradle} fill="none" stroke={fill} strokeWidth={3.25} strokeLinecap="round" />
    </g>
  );
};

/** The icon's AI sparkle, `w` pixels wide. */
const Sparkle: React.FC<{ cx: number; cy: number; w: number; rot?: number; fill: string; opacity?: number }> = ({ cx, cy, w, rot = 0, fill, opacity = 1 }) =>
  opacity <= 0.002 || w <= 0 ? null : (
    <g opacity={clamp(opacity)} transform={`translate(${cx.toFixed(2)} ${cy.toFixed(2)}) rotate(${rot.toFixed(2)}) scale(${(w / 27).toFixed(4)}) translate(-48 -25.75)`}>
      <path d={MARK.sparkle} fill={fill} />
    </g>
  );

const Icon24: React.FC<{ d: string; cx: number; cy: number; s: number; fill: string }> = ({ d, cx, cy, s, fill }) => (
  <path d={d} fill={fill} transform={`translate(${(cx - s / 2).toFixed(2)} ${(cy - s / 2).toFixed(2)}) scale(${(s / 24).toFixed(4)})`} />
);

const CAPTIONS: Record<string, Span[]> = {
  clean: [{ text: "AI " }, { text: "cleans it up.", accent: true }],
  find: [{ text: "Find " }, { text: "any thought.", accent: true }],
  chat: [{ text: "Chat with " }, { text: "your notes.", accent: true }],
  offline: [{ text: "Cloud AI or " }, { text: "fully offline.", accent: true }],
  colors: [{ text: "In " }, { text: "your colors.", accent: true }],
};

// ------------------------------------------------------------------ film
export const Film: React.FC<FilmProps> = ({ format, mode, withAudio, skip = 0 }) => {
  const frame = useCurrentFrame();
  const { width: W, height: H } = useVideoConfig();
  const ready = useFontsReady();
  const L = React.useMemo(() => (ready ? buildLayout(format) : null), [ready, format]);
  if (!L) return null;
  const t = frame / FPS + skip; // film time; 9:16 skips the quiet opening and starts on the voice
  // The website composition adds canvas above and below the 9:16 artwork.
  const top = -(H - SIZE[format].H) / 2;
  const corners = [[0, top], [W, top], [0, top + H], [W, top + H]];
  const farthest = (x: number, y: number) => Math.max(...corners.map(([a, b]) => Math.hypot(a - x, b - y)));
  const W0 = WORLDS[mode][0];
  const dark = mode === "dark";
  const cx = W / 2;
  const origins: Origin[] = SWEEP_TO.map((i) => {
    const s = L.swatch(i);
    return { x: s.cx, y: s.cy, rMax: farthest(s.cx, s.cy) + 80 };
  });
  const pal = (x: number, y: number) => palAt(t, mode, x, y, origins);
  const P0 = pal(L.icon.cx, L.icon.cy); // icon colour
  const sceneEls: React.ReactNode[] = []; // the app screen (clipped while it folds into the icon)
  const els: React.ReactNode[] = [];
  const noteEls: React.ReactNode[] = []; // copy that moves with the screen while it folds
  const C = L.chat;

  // ---------------- "Just talk." (the 9:16 cut opens straight on the voice instead)
  if (!skip) {
    const a = E.out(inv(t, 0.08, 0.6));
    const o = E.in(inv(t, T.justTalkOut, T.justTalkOut + 0.32));
    const S = L.S.justTalk;
    els.push(
      <Txt key="jt" x={cx} y={S.y + (1 - a) * 26 - o * 30} size={S.size} weight={W_TITLE} fill={rgba(W0.ink)} anchor="middle" opacity={a * (1 - o)}>
        Just <tspan fill={rgba(W0.text)}>talk.</tspan>
      </Txt>,
    );
  }

  // ---------------- the voice as a recorder timeline
  // A faint rail of dots marks the time to come; each slice of the voice grows out of its dot
  // as the playhead passes. Hesitations ("So,", "um…", "uh…", "oh,") are recorded in a muted
  // ink, so the stumbles show in the waveform as well as in the copy.
  const G = cardGeom(gSpecAt(L, t));
  const play0 = cardGeom(gSpecAt(L, T.split)).play;
  const Wv = L.S.wave;
  const bw = Wv.bw;
  const midX = (Wv.x0 + Wv.x1) / 2;
  const grow = (b: { t: number }, ts: number) => (ts < V + b.t ? 0 : clamp(spring(ts, V + b.t, 2.4, 0.55), 0, 1.25));
  if (t < T.split + 0.1) {
    const railFade = 1 - E.inOut(inv(t, T.clean, T.clean + 0.5));
    const fillerBars: Record<number, number[]> = {};
    L.bars.forEach((b, bi) => {
      const g = grow(b, t);
      const pos = (b.x - Wv.x0) / (Wv.x1 - Wv.x0);
      const railIn = E.out(inv(t, 0.3 + pos * 0.5, 0.75 + pos * 0.5));
      const dotA = 0.18 * railIn * railFade * (1 - clamp(g * 3));
      if (dotA > 0.003) sceneEls.push(<Capsule key={`d${bi}`} x={b.x - bw / 2} y={Wv.y - bw / 2} w={bw} h={bw} fill={rgba(W0.ink)} opacity={dotA} />);
      if (g <= 0) return;
      if (b.kind === "filler") {
        (fillerBars[ORDER[b.word]] ??= []).push(bi); // drawn below as one falling piece
        return;
      }
      let h = bw + (b.h - bw) * g;
      let x = b.x;
      let y = Wv.y;
      let a = 1;
      let col: RGB = W0.ring;
      if (b.kind === "helper") {
        const j = ORDER[b.word];
        const k = E.inOut(inv(t, T.clean + 0.45 + 0.05 * j, T.clean + 0.95 + 0.05 * j));
        h = lerp(h, bw, k);
        a *= 1 - k;
        col = mix(W0.ring, W0.ink, k * 0.6);
      } else {
        // kept slices close ranks, then fly into the note's play button
        const c = E.inOut(inv(t, T.contract - 0.25, T.contract + 0.35));
        x = lerp(b.x, b.cx, c);
        const f = E.inOut(inv(t, T.split - 0.34, T.split + 0.04));
        if (f > 0) {
          x = lerp(midX, play0.cx, f) + (x - midX) * Math.pow(1 - f, 1.4);
          y = lerp(Wv.y, play0.cy, f) - Math.sin(Math.PI * f) * 70;
          h = lerp(h, bw, clamp(f * 1.5));
          a *= 1 - inv(f, 0.75, 1);
        }
      }
      sceneEls.push(<Capsule key={`b${bi}`} x={x - bw / 2} y={y - h / 2} w={bw} h={h} fill={rgba(col)} opacity={a} />);
    });
    // fillers fall away with their words (same timing), sampled across the shutter
    Object.entries(fillerBars).forEach(([js, ids]) => {
      const j = Number(js);
      const t0 = T.clean + 0.1 * j;
      const fall = (ts: number) => E.in(inv(ts, t0, t0 + 0.8));
      const d = inv(t, t0, t0 + 0.8);
      if (d >= 1) return;
      const n = clamp(Math.ceil(((fall(t + SH / 2) - fall(t - SH / 2)) * 240) / 2.5), 1, 12);
      const baseA = 0.32 * (1 - E.inQuad(d));
      const pivot = L.bars[ids[0]].seg;
      for (let si = 0; si < n; si++) {
        const ts = n === 1 ? t : t + (si / (n - 1) - 0.5) * SH;
        const e = fall(ts);
        sceneEls.push(
          <g key={`f${j}s${si}`} opacity={1 / (si + 1)} transform={`translate(0 ${(e * 240).toFixed(2)}) rotate(${(e * (j % 2 ? 10 : -8)).toFixed(3)} ${pivot.toFixed(1)} ${Wv.y})`}>
            {ids.map((bi) => {
              const b = L.bars[bi];
              const h = bw + (b.h - bw) * grow(b, t);
              return <Capsule key={bi} x={b.x - bw / 2} y={Wv.y - h / 2} w={bw} h={h} fill={rgba(W0.ink)} opacity={baseA} />;
            })}
          </g>,
        );
      }
    });
    // playhead
    const pa = E.out(inv(t, V - 0.3, V)) * (1 - E.inOut(inv(t, V + VOICE_DUR + 0.05, V + VOICE_DUR + 0.45)));
    if (pa > 0.003) {
      const px = Wv.x0 + clamp((t - V) / VOICE_DUR) * (Wv.x1 - Wv.x0) + Wv.pitch * 0.9;
      const ph = Wv.maxH + 44;
      sceneEls.push(
        <g key="ph" opacity={pa}>
          <Capsule x={px - 9} y={Wv.y - ph / 2 - 6} w={18} h={ph + 12} fill={rgba(W0.ring)} opacity={0.12} />
          <Capsule x={px - 2} y={Wv.y - ph / 2} w={4} h={ph} fill={rgba(W0.ring)} />
          <circle cx={px} cy={Wv.y - ph / 2} r={7} fill={rgba(W0.ring)} />
        </g>,
      );
    }
  }

  // ---------------- cards, search
  if (t < T.toChat) {
    // Groceries card background grows around the note as the voice lands in its play button
    const a = E.inOut(inv(t, T.split - 0.2, T.split + 0.3));
    if (a > 0.002) {
      const c = scaleSpec(G.c, lerp(0.94, 1, a));
      const hit = kHit(t);
      sceneEls.unshift(
        <rect key="gcard" x={c.x} y={c.y} width={c.w} height={c.h} rx={c.r} fill={rgba(mix(W0.surface, W0.container, hit))} stroke={rgba(W0.ring, 0.65 * hit)} strokeWidth={3} opacity={a} />,
      );
    }
  }
  if (t >= T.toCards && t < T.toChat + 0.45) {
    const exit = E.in(inv(t, T.toChat, T.toChat + 0.4));
    const dim = lerp(1, 0.36, E.inOut(inv(t, T.match, T.match + 0.4)));
    CARDS.forEach((card, slot) => {
      if (slot === GROCERY_SLOT) return;
      const o = slot - 1;
      const p = E.out(inv(t, T.toCards + 0.45 + 0.09 * o, T.toCards + 1.0 + 0.09 * o));
      const op = p * dim * (1 - exit);
      if (op <= 0.002) return;
      const g: CardGeom = cardGeom(L.slot(slot));
      const dy = (1 - p) * 50 + exit * 60;
      sceneEls.push(
        <g key={`card${slot}`} opacity={op} transform={`translate(0 ${dy.toFixed(2)})`}>
          <rect x={g.c.x} y={g.c.y} width={g.c.w} height={g.c.h} rx={g.c.r} fill={rgba(W0.surface)} />
          <Txt x={g.title.x} y={g.title.y} size={g.title.size} weight={W_CARD} fill={rgba(W0.ink)}>{card.title}</Txt>
          <Txt x={g.sum.x} y={g.sum.y} size={g.sum.size} weight={W_SUM} fill={rgba(W0.muted)}>{card.sum}</Txt>
          <Txt x={g.meta.x} y={g.meta.y} size={g.meta.size} weight={W_META} fill={rgba(W0.muted)} opacity={0.8}>{card.meta}</Txt>
          <PlayButton cx={g.play.cx} cy={g.play.cy} d={g.play.d} P={W0} />
        </g>,
      );
    });
    // search field
    const pa = E.out(inv(t, T.pill, T.pill + 0.5)) * (1 - E.inOut(inv(t, T.toChat, T.toChat + 0.3)));
    if (pa > 0.002) {
      const S = L.S.pill;
      const x0 = cx - S.w / 2;
      const y0 = S.cy - S.h / 2 + (1 - pa) * 20;
      const n = Math.floor(clamp(inv(t, T.type, T.type + 0.5)) * 4 + 1e-6);
      const typed = "milk".slice(0, n);
      const tx = x0 + S.h * 0.95;
      const caretOn = (t * 1.9) % 1 < 0.55 && t < T.match + 0.7;
      const cxm = x0 + S.h * 0.5;
      const cym = y0 + S.h / 2;
      const ir = S.h * 0.16;
      sceneEls.push(
        <g key="pill" opacity={pa}>
          <rect x={x0} y={y0} width={S.w} height={S.h} rx={S.h / 2} fill={rgba(W0.high)} />
          <circle cx={cxm - ir * 0.25} cy={cym - ir * 0.25} r={ir} fill="none" stroke={rgba(W0.muted)} strokeWidth={S.h * 0.045} />
          <line x1={cxm + ir * 0.5} y1={cym + ir * 0.5} x2={cxm + ir * 1.15} y2={cym + ir * 1.15} stroke={rgba(W0.muted)} strokeWidth={S.h * 0.045} strokeLinecap="round" />
          <Txt x={tx} y={cym + S.size * 0.36} size={S.size} weight={W_SUM} fill={rgba(W0.ink)}>{typed}</Txt>
          {caretOn ? <rect x={tx + em(typed, W_SUM) * S.size + 4} y={cym - S.size * 0.5} width={3} height={S.size} rx={1.5} fill={rgba(W0.text)} /> : null}
        </g>,
      );
    }
  }

  // ---------------- spoken words → the note
  const toChip = kChat(t);
  WORDS.forEach((w, i) => {
    const b = L.speech[i];
    const a = E.out(inv(t, V + w.at - 0.05, V + w.at + 0.26));
    if (a <= 0) return;
    let x = b.x;
    let y = b.y + (1 - a) * 22;
    let size = b.size;
    let op = a;
    let weight = W_SPEECH;
    if (w.kind === "filler") {
      // a hesitation stammers in (a short decaying shake), then falls away during the clean-up
      const j = ORDER[i];
      x += wobble(t, V + w.at, 9, 7) * 7;
      const t0 = T.clean + 0.1 * j;
      const fall = (ts: number) => E.in(inv(ts, t0, t0 + 0.8));
      const n = clamp(Math.ceil(((fall(t + SH / 2) - fall(t - SH / 2)) * 240) / 2.5), 1, 12);
      const d = inv(t, t0, t0 + 0.8);
      const baseOp = op * 0.42 * (1 - E.inQuad(d));
      for (let si = 0; si < n; si++) {
        const ts = n === 1 ? t : t + (si / (n - 1) - 0.5) * SH;
        const e = fall(ts);
        els.push(
          <g key={`w${i}s${si}`} opacity={1 / (si + 1)}>
            <Txt x={x} y={y + e * 240} size={size} weight={weight} fill={rgba(W0.ink)} opacity={baseOp} rotate={e * (j % 2 ? 10 : -8)}>{w.text}</Txt>
          </g>,
        );
      }
      return;
    }
    if (w.kind === "helper") {
      const j = ORDER[i];
      const d = E.inOut(inv(t, T.clean + 0.45 + 0.05 * j, T.clean + 0.95 + 0.05 * j));
      y -= d * 20;
      op *= 0.92 * (1 - d);
      els.push(<Txt key={`w${i}`} x={x} y={y} size={size} weight={weight} fill={rgba(W0.ink)} opacity={op}>{w.text}</Txt>);
      return;
    }
    // kept word: glide into the card's preview line
    const j = ORDER[i];
    // "bread", "and", "milk" settle first; "eggs." (upper line, ends up leftmost) comes down
    // last on an arc above them, so no two words ever cross.
    const delay = [0.38, 0, 0.08, 0.14][j];
    const raw = inv(t, T.glide + delay, T.glide + 0.85 + delay);
    const g = E.inOut(raw);
    const sumB = G.sum;
    const tx = sumB.x + L.sumTok[i] * sumB.size;
    x = lerp(b.x, tx, j === 0 ? E.out(raw) : g);
    y = lerp(y, sumB.y, g) + Math.sin(Math.PI * g) * b.size * [-0.9, 0.45, 0.2, 0.3][j];
    size = lerp(b.size, sumB.size, g);
    weight = lerp(W_SPEECH, W_SUM, g);
    const out = 1 - E.inOut(inv(t, T.toChat, T.toChat + 0.25));
    op *= out;
    if (op <= 0.002) return;
    const col = rgba(mix(W0.ink, W0.muted, g));
    const swap = E.inOut(inv(g, 0.25, 0.7));
    // search hit: "milk" highlighted inside the lifted card
    if (w.to === "milk." && t >= T.match) {
      const h = kHit(t);
      const mw = em("milk", W_SUM) * size;
      els.push(<rect key="hl" x={x - 5} y={y - size * 0.84} width={(mw + 10) * h} height={size * 1.12} rx={size * 0.22} fill={rgba(W0.ring, (dark ? 0.32 : 0.2) * out)} />);
    }
    if (swap < 1) els.push(<Txt key={`w${i}a`} x={x} y={y} size={size} weight={weight} fill={col} opacity={op * (1 - swap)}>{w.text}</Txt>);
    if (swap > 0) els.push(<Txt key={`w${i}b`} x={x} y={y} size={size} weight={weight} fill={col} opacity={op * swap}>{w.to}</Txt>);
  });

  // ---------------- title "Groceries", written letter by letter; meta; play button
  if (t >= T.title && t < T.toChat) {
    const tb = G.title;
    [...TITLE].forEach((ch, i) => {
      const a = E.out(inv(t, T.title + i * 0.045, T.title + i * 0.045 + 0.32));
      const x = tb.x + (i ? em(TITLE.slice(0, i), W_CARD) : 0) * tb.size;
      els.push(
        <Txt key={`t${i}`} x={x} y={tb.y + (1 - a) * 16} size={tb.size} weight={W_CARD} fill={rgba(W0.ink)} opacity={a}>
          {ch}
        </Txt>,
      );
    });
  }
  if (t >= T.title && t < T.toChat + 0.4) {
    const ma = E.out(inv(t, T.split + 0.15, T.split + 0.6)) * (1 - E.inOut(inv(t, T.toChat, T.toChat + 0.25)));
    els.push(<Txt key="meta" x={G.meta.x} y={G.meta.y + (1 - ma) * 10} size={G.meta.size} weight={W_META} fill={rgba(W0.muted)} opacity={ma * 0.8}>{META}</Txt>);
  }
  if (t >= T.split && t < T.toChat) {
    const s = clamp(spring(t, T.split, 2.2, 0.5), 0, 1.2);
    els.push(<PlayButton key="gplay" cx={G.play.cx} cy={G.play.cy} d={G.play.d * s} P={W0} />);
  }

  // ---------------- chat about the note
  // The Groceries card shrinks into a context chip at the top (its play button becomes the
  // chip's microphone); a question is sent; the answer streams in from the AI, which knows
  // what was said in the note.
  const chatOn = t >= T.toChat;
  const textFade = 1 - kToBars(t);
  const folding = t >= T.toIcon;
  const copyEls = folding ? noteEls : sceneEls;
  if (chatOn) {
    const g0 = cardGeom(gSpecAt(L, T.toChat));
    const k = toChip;
    const ch = C.chip;
    const rx = lerp(g0.c.x, ch.x, k);
    const ry = lerp(g0.c.y, ch.y, k);
    const rw = lerp(g0.c.w, ch.w, k);
    const rh = lerp(g0.c.h, ch.h, k);
    sceneEls.push(<rect key="chip" x={rx} y={ry} width={rw} height={rh} rx={lerp(g0.c.r, ch.h / 2, k)} fill={rgba(W0.container)} stroke={rgba(W0.ring, 0.65 * (1 - k))} strokeWidth={3} />);
    const tb = { x: lerp(g0.title.x, ch.title.x, k), y: lerp(g0.title.y, ch.title.y, k), size: lerp(g0.title.size, ch.title.size, k) };
    copyEls.push(<Txt key="chipT" x={tb.x} y={tb.y} size={tb.size} weight={W_CARD} fill={rgba(W0.ink)} opacity={textFade}>{TITLE}</Txt>);
    copyEls.push(<Txt key="chipD" x={ch.dur.x} y={ch.dur.y} size={ch.dur.size} weight={W_META} fill={rgba(W0.muted)} opacity={E.inOut(inv(k, 0.8, 1)) * textFade}>{DURATION_LABEL}</Txt>);
    if (!folding) {
      // the play button rides the card's right edge and shrinks away; the chip's microphone
      // pops in at its own place (so it never slides across the title)
      const ps = 1 - E.inOut(inv(k, 0, 0.45));
      if (ps > 0.002) sceneEls.push(<PlayButton key="chipPlay" cx={rx + rw - (g0.c.x + g0.c.w - g0.play.cx)} cy={ry + rh / 2} d={g0.play.d * ps} P={W0} />);
      const ms = clamp(spring(t, T.toChat + 0.32, 2.6, 0.55), 0, 1.2);
      if (ms > 0.002)
        sceneEls.push(
          <g key="chipMic">
            <circle cx={ch.mic.cx} cy={ch.mic.cy} r={(ch.mic.d / 2) * ms} fill={rgba(W0.ring)} />
            <MicGlyph cx={ch.mic.cx} cy={ch.mic.cy} d={ch.mic.d * ms} fill={rgba(W0.bg)} />
          </g>,
        );
    }

    // the question
    if (t >= T.ask) {
      const u = C.user;
      const p = clamp(spring(t, T.ask, 2.6, 0.6), 0, 1.15);
      const tf = `translate(${u.x + u.w} ${u.y + u.h}) scale(${p.toFixed(4)}) translate(${-(u.x + u.w)} ${-(u.y + u.h)})`;
      const op = Math.min(1, p * 3);
      if (!folding) sceneEls.push(<g key="ubub" transform={tf} opacity={op}><Capsule x={u.x} y={u.y} w={u.w} h={u.h} r={u.r} fill={rgba(W0.ring)} /><Txt x={u.text.x} y={u.text.y} size={u.text.size} weight={W_MSG} fill={rgba(W0.bg)}>{QUESTION}</Txt></g>);
      else noteEls.push(<Txt key="utext" x={u.text.x} y={u.text.y} size={u.text.size} weight={W_MSG} fill={rgba(W0.bg)} opacity={textFade}>{QUESTION}</Txt>);
    }

    // the answer: avatar, typing dots, then the reply streams in word by word
    if (t >= T.answer - 0.15) {
      const A = C.ai;
      const av = A.av;
      const pa = clamp(spring(t, T.answer - 0.15, 2.4, 0.6), 0, 1.15);
      sceneEls.push(<circle key="av" cx={av.cx} cy={av.cy} r={(av.d / 2) * pa} fill={rgba(W0.container)} />);
      if (!folding) {
        const tw = Math.sin(Math.PI * clamp(inv(t, T.toggle + 0.2, T.toggle + 0.6))); // a twinkle once it runs offline
        sceneEls.push(<Sparkle key="avS" cx={av.cx} cy={av.cy} w={av.d * 0.56 * pa * (1 + 0.25 * tw)} rot={90 * E.inOut(inv(t, T.toggle + 0.2, T.toggle + 0.6))} fill={rgba(W0.ring)} />);
      }
      if (t >= T.answer) {
        const sh = 2.15 * A.size;
        const sw0 = 2.8 * A.size;
        const e = E.inOut(inv(t, T.answer + 0.45, T.answer + 0.8));
        const bw_ = lerp(sw0, A.w, e);
        const bh = lerp(sh, A.h, e);
        const p = clamp(spring(t, T.answer, 2.6, 0.6), 0, 1.15);
        if (!folding) {
          const tf = `translate(${A.x} ${A.y}) scale(${p.toFixed(4)}) translate(${-A.x} ${-A.y})`;
          const dots = [0, 1, 2].map((i) => {
            const bounce = Math.max(0, Math.sin(2 * Math.PI * (t * 2.2 - i * 0.18))) * 0.16 * A.size;
            return <circle key={i} cx={A.x + sw0 / 2 + (i - 1) * 0.42 * A.size} cy={A.y + sh / 2 - bounce} r={0.12 * A.size} fill={rgba(W0.muted)} opacity={1 - e} />;
          });
          sceneEls.push(<g key="abub" transform={tf} opacity={Math.min(1, p * 3)}><Capsule x={A.x} y={A.y} w={bw_} h={bh} r={A.r} fill={rgba(W0.high)} />{dots}</g>);
        }
        A.words.forEach((wd, i) => {
          const s0 = T.answer + 0.72 + 0.085 * i;
          const a = E.out(inv(t, s0, s0 + 0.22));
          if (a <= 0) return;
          copyEls.push(<Txt key={`aw${i}`} x={wd.x} y={wd.y + (1 - a) * 8} size={wd.size} weight={W_MSG} fill={rgba(W0.ink)} opacity={a * textFade}>{wd.text}</Txt>);
        });
      }
    }

    // Cloud | Offline: the same chat, switched to the on-device model
    if (t >= T.seg && t < T.toIcon + 0.05) {
      const S = C.seg;
      const sa = clamp(spring(t, T.seg, 2.4, 0.62), 0, 1.15);
      const ex = E.in(inv(t, T.toIcon - 0.35, T.toIcon));
      const op = Math.min(1, sa) * (1 - ex);
      const dy = (1 - Math.min(sa, 1)) * 24 + ex * 20;
      const sel = kSel(t);
      const x0 = S.cx - S.w / 2;
      const y0 = S.cy - S.h / 2;
      const inset = 6;
      const half = S.w / 2 - inset;
      // the pill stretches: its leading edge moves first, the trailing edge catches up
      const q = inv(t, T.toggle, T.toggle + 0.4);
      const lead = E.inOut(clamp(q * 1.35));
      const trail = E.inOut(clamp(q * 1.35 - 0.35));
      const pl = x0 + inset + half * trail;
      const pr = x0 + inset + half + half * lead;
      const segs = [
        { label: "Cloud", icon: CLOUD, cx: S.cx - S.w / 4, on: 1 - sel },
        { label: "Offline", icon: AIRPLANE, cx: S.cx + S.w / 4, on: sel },
      ];
      const sz = S.size;
      sceneEls.push(
        <g key="seg" opacity={op} transform={`translate(0 ${dy.toFixed(2)})`}>
          <rect x={x0} y={y0} width={S.w} height={S.h} rx={S.h / 2} fill={rgba(W0.high)} />
          <rect x={pl} y={y0 + inset} width={pr - pl} height={S.h - 2 * inset} rx={(S.h - 2 * inset) / 2} fill={rgba(W0.ring)} />
          {segs.map((s, i) => {
            const lw = em(s.label, 600) * sz;
            const total = sz * 1.05 + 0.32 * sz + lw;
            const sx = s.cx - total / 2;
            const col = rgba(mix(W0.muted, W0.bg, s.on));
            return (
              <g key={i}>
                <Icon24 d={s.icon} cx={sx + (sz * 1.05) / 2} cy={S.cy} s={sz * 1.05} fill={col} />
                <Txt x={sx + sz * 1.05 + 0.32 * sz} y={S.cy + sz * 0.36} size={sz} weight={600} fill={col}>{s.label}</Txt>
              </g>
            );
          })}
          <Txt x={C.status.cx} y={C.status.y} size={C.status.size} weight={W_META} fill={rgba(W0.muted)} anchor="middle" opacity={1 - sel}>{STATUS[0]}</Txt>
          <Txt x={C.status.cx} y={C.status.y} size={C.status.size} weight={W_META} fill={rgba(W0.muted)} anchor="middle" opacity={sel}>{STATUS[1]}</Txt>
        </g>,
      );
    }
  }

  // ---------------- the app folds into its icon (the app's launch reveal, played backwards)
  // The screen is seen through a circle that shrinks onto the icon while it takes on the
  // icon's colour; the question and the answer become the icon's two lines, the note's
  // microphone becomes the icon's microphone and the AI's sparkle flies into its place.
  const finale: React.ReactNode[] = [];
  let clip: { x: number; y: number; r: number; tint: number; tf: string } | null = null;
  if (folding) {
    const c0 = { x: C.box.cx, y: C.box.cy };
    const rCover = farthest(c0.x, c0.y) * 1.02;
    const halfDiag = Math.hypot(C.box.hw, C.box.hh);
    const foldAt = (ts: number) => {
      const Mi = markAt(L, ts);
      const k = kCollapse(ts);
      const r = Math.exp(lerp(Math.log(rCover), Math.log(Mi.R), k));
      // once the circle is smaller than the chat, the chat shrinks with it
      const sc = Math.min(1, (0.86 * r) / halfDiag);
      return { x: lerp(c0.x, Mi.ic.cx, k), y: lerp(c0.y, Mi.ic.cy, k), r, sc, M: Mi };
    };
    const onFold = (fo: { x: number; y: number; sc: number }, x: number, y: number) => ({ x: fo.x + (x - c0.x) * fo.sc, y: fo.y + (y - c0.y) * fo.sc });
    // While the screen folds, the icon's marks are laid out on the shrinking circle itself
    // (capped in size), so everything in flight stays inside it.
    const frameAt = (ts: number): MarkFrame => {
      const fo = foldAt(ts);
      if (kCollapse(ts) >= 1) return fo.M;
      const R = Math.min(fo.r, 1.4 * fo.M.R);
      const u = (2 * R) / 72;
      return { ic: { cx: fo.x, cy: fo.y, s: fo.M.ic.s }, R, u, x: (v: number) => fo.x + (v - 36) * u, y: (v: number) => fo.y + (v - 36) * u };
    };
    const M = markAt(L, t);
    const fo = foldAt(t);
    if (kCollapse(t) < 1) clip = { x: fo.x, y: fo.y, r: fo.r, tint: kTint(t), tf: `translate(${fo.x.toFixed(2)} ${fo.y.toFixed(2)}) scale(${fo.sc.toFixed(4)}) translate(${(-c0.x).toFixed(2)} ${(-c0.y).toFixed(2)})` };
    else finale.push(<circle key="disc" cx={M.ic.cx} cy={M.ic.cy} r={M.R} fill={rgba(P0.tile)} />);

    const finaleEls = (ts: number) => {
      const out: React.ReactNode[] = [];
      const Mk = frameAt(ts);
      const fs = foldAt(ts);
      const a1 = kToBars(ts);
      const m = kToMark(ts);
      const lw = MARK.lineW * Mk.u;
      // the two messages → the two lines
      const src = [
        { b: C.user, c: W0.ring },
        { b: C.ai, c: W0.high },
      ];
      src.forEach(({ b, c }, i) => {
        const q = onFold(fs, b.x, b.y);
        const [lx0, lx1, ly] = MARK.lines[i];
        const e = E.inOut(clamp(m * 1.1 - i * 0.1));
        const w = lerp(b.w * fs.sc, (lx1 - lx0) * Mk.u + lw, e);
        const h = lerp(b.h * fs.sc, lw, e);
        const x = lerp(q.x, Mk.x(lx0) - lw / 2, e);
        const y = lerp(q.y + (b.h * fs.sc) / 2, Mk.y(ly), e) - h / 2;
        out.push(<Capsule key={`ln${i}`} x={x} y={y} w={w} h={h} r={lerp(b.r * fs.sc, lw / 2, e)} fill={rgba(mix(c, P0.on, a1))} />);
      });
      // the note's microphone → the icon's microphone (the cradle draws on once it lands)
      const mq = onFold(fs, C.chip.mic.cx, C.chip.mic.cy);
      const md = C.chip.mic.d * fs.sc;
      const bx = lerp(mq.x - md / 2, Mk.x(16), m);
      const by = lerp(mq.y - md / 2, Mk.y(11.5), m);
      const bwd = lerp(md, 11.5 * Mk.u, m);
      const bht = lerp(md, 20.5 * Mk.u, m);
      out.push(<rect key="cap" x={bx} y={by} width={bwd} height={bht} rx={Math.min(bwd, bht) / 2} fill={rgba(mix(W0.ring, P0.on, a1))} />);
      out.push(<MicGlyph key="mg" cx={bx + bwd / 2} cy={by + bht / 2} d={md} fill={rgba(W0.bg)} opacity={1 - a1} />);
      const cr = E.out(inv(ts, T.toIcon + 0.8, T.toIcon + 1.2));
      if (cr > 0.002)
        out.push(
          <g key="cradle" transform={`translate(${Mk.x(0).toFixed(2)} ${Mk.y(0).toFixed(2)}) scale(${Mk.u.toFixed(4)})`}>
            <path d={MARK.cradle} pathLength={1} fill="none" stroke={rgba(P0.on)} strokeWidth={3.25} strokeLinecap="round" strokeDasharray={`${cr.toFixed(4)} 2`} />
          </g>,
        );
      // the AI's sparkle → the icon's sparkle
      const av = C.ai.av;
      const sq = onFold(fs, av.cx, av.cy);
      const slot = { x: Mk.x(MARK.sparkC[0]), y: Mk.y(MARK.sparkC[1]) };
      const f = E.inOut(inv(ts, T.toIcon + 0.2, T.ringEnd));
      const dx = slot.x - sq.x;
      const dy = slot.y - sq.y;
      const dl = Math.hypot(dx, dy) || 1;
      const bump = Math.sin(Math.PI * f) * 0.35 * Mk.R;
      const twinkle = Math.sin(Math.PI * clamp(inv(ts, T.snap - 0.05, T.snap + 0.4)));
      const wpx = lerp(av.d * 0.56 * fs.sc, 27 * Mk.u, f) * (1 + 0.12 * wobble(ts, T.ringEnd, 2.4, 6) + 0.22 * twinkle);
      out.push(
        <Sparkle key="spark" cx={lerp(sq.x, slot.x, f) + (dy / dl) * bump} cy={lerp(sq.y, slot.y, f) - (dx / dl) * bump} w={wpx} rot={(1 - f) * -120 + 90 * E.inOut(inv(ts, T.snap - 0.05, T.snap + 0.45))} fill={rgba(mix(W0.ring, P0.on, E.inOut(inv(f, 0.3, 0.9))))} />,
      );
      // landing ripple
      const q = inv(ts, T.ringEnd - 0.02, T.ringEnd + 0.6);
      if (q > 0 && q < 1) {
        const e = E.out(q);
        out.push(<circle key="ripple" cx={Mk.ic.cx} cy={Mk.ic.cy} r={Mk.R * (1 + 0.32 * e)} fill="none" stroke={rgba(P0.tile, 0.5 * (1 - e))} strokeWidth={2 + 8 * (1 - e)} />);
      }
      return out;
    };
    // 180° shutter: fast moves (the marks flying into the icon, the sparkle's swoop) are
    // averaged over sub-frame samples; stacking sample i at opacity 1/(i+1) is an exact average.
    const probe = (ts: number) => {
      const Mk = frameAt(ts);
      const fs = foldAt(ts);
      const m = kToMark(ts);
      const f = E.inOut(inv(ts, T.toIcon + 0.2, T.ringEnd));
      const mq = onFold(fs, C.chip.mic.cx, C.chip.mic.cy);
      const sq = onFold(fs, C.ai.av.cx, C.ai.av.cy);
      return [lerp(mq.x, Mk.x(21.75), m), lerp(mq.y, Mk.y(21.75), m), lerp(sq.x, Mk.x(48), f), lerp(sq.y, Mk.y(25.75), f)];
    };
    const A = probe(t - SH / 2);
    const B = probe(t + SH / 2);
    const travel = Math.max(Math.hypot(B[0] - A[0], B[1] - A[1]), Math.hypot(B[2] - A[2], B[3] - A[3]));
    const n = clamp(Math.ceil(travel / 3), 1, 12);
    const samples = n === 1 ? [t] : Array.from({ length: n }, (_, i) => t + (i / (n - 1) - 0.5) * SH);
    samples.forEach((ts, si) => finale.push(<g key={`fs${si}`} opacity={1 / (si + 1)}>{finaleEls(ts)}</g>));
  }

  // ---------------- "In your colors": the app's colour swatches; each tap spreads a new world
  if (t >= T.sweeps[0] - 0.4 && t < T.endMove) {
    const exit = E.in(inv(t, T.sweeps[3] + 0.5, T.sweeps[3] + 0.85));
    let sel = 0;
    let selX = L.swatch(0).cx;
    SWEEP_TO.forEach((to, k) => {
      const s0 = T.sweeps[k];
      if (t < s0 - 0.14) return;
      const e = E.inOut(inv(t, s0 - 0.14, s0 + 0.1));
      selX = lerp(L.swatch(sel).cx, L.swatch(to).cx, e);
      sel = to;
      const q = inv(t, s0, s0 + 0.5);
      if (q > 0 && q < 1) {
        const s = L.swatch(to);
        els.push(<circle key={`tap${k}`} cx={s.cx} cy={s.cy} r={(s.d / 2) * (1 + 0.9 * E.out(q))} fill="none" stroke={rgba(pal(s.cx, s.cy).ink, 0.3 * (1 - q))} strokeWidth={3} />);
      }
    });
    SWATCHES.forEach((c, i) => {
      const s = L.swatch(i);
      const a = clamp(spring(t, T.sweeps[0] - 0.38 + 0.05 * i, 2.4, 0.6), 0, 1.2);
      if (a <= 0.002) return;
      els.push(<circle key={`sw${i}`} cx={s.cx} cy={s.cy + (1 - Math.min(a, 1)) * 16} r={(s.d / 2) * a * (1 - 0.25 * exit)} fill={c} opacity={Math.min(1, a) * (1 - exit)} />);
    });
    const s0 = L.swatch(0);
    const ra = E.out(inv(t, T.sweeps[0] - 0.2, T.sweeps[0] + 0.1)) * (1 - exit);
    if (ra > 0.002) els.push(<circle key="selring" cx={selX} cy={s0.cy} r={s0.d / 2 + 9} fill="none" stroke={rgba(pal(selX, s0.cy).ink)} strokeWidth={4} opacity={ra} />);
  }

  // ---------------- captions
  TL.captions.forEach((c) => {
    if (t < c.in || t > c.out + 0.35) return;
    const a = E.out(inv(t, c.in, c.in + 0.45));
    const o = E.in(inv(t, c.out, c.out + 0.3));
    const S = L.S.caption;
    const y = S.y + (1 - a) * 26 - o * 14;
    const P = pal(cx, y - S.size * 0.35);
    els.push(
      <Txt key={`cap-${c.id}`} x={cx} y={y} size={S.size} weight={W_CAP} fill={rgba(P.ink)} anchor="middle" opacity={a * (1 - o)}>
        {CAPTIONS[c.id].map((s, i) => (
          <tspan key={i} fill={s.accent ? rgba(P.text) : undefined}>{s.text}</tspan>
        ))}
      </Txt>,
    );
  });

  // ---------------- wordmark
  if (t >= T.wordmark) {
    const p = E.out(inv(t, T.wordmark, T.wordmark + 0.7));
    const b = L.endWord;
    const ink = rgba(P0.ink);
    if (L.f === "16x9") {
      els.push(
        <g key="wm">
          <clipPath id="wmclip">
            <rect x={b.x - 8} y={b.y - b.size * 1.1} width={(L.wmW + 40) * p + 1} height={b.size * 1.5} />
          </clipPath>
          <g clipPath="url(#wmclip)">
            <Txt x={b.x - (1 - p) * 70} y={b.y} size={b.size} weight={W_TITLE} fill={ink} opacity={E.out(inv(t, T.wordmark, T.wordmark + 0.4))}>
              {WORDMARK}
            </Txt>
          </g>
        </g>,
      );
    } else {
      els.push(
        <Txt key="wm" x={b.x} y={b.y + (1 - p) * 34} size={b.size} weight={W_TITLE} fill={ink} opacity={p}>
          {WORDMARK}
        </Txt>,
      );
    }
  }

  // ---------------- background: the sweeps as one smooth radial gradient from the tapped swatch
  let ok = 0;
  T.sweeps.forEach((s0, k) => (t >= s0 - 0.1 ? (ok = k) : null));
  const O = origins[ok];
  const rTot = O.rMax + BAND;
  const moving = Math.max(...T.sweeps.map((s0, k) => Math.sin(Math.PI * clamp(inv(t, s0 - 0.1, s0 + T.sweepDurs[k] + 0.15)))));
  const grainA = (dark ? 0.06 : 0.045) * moving;
  const STOPS = 40;
  const bgStops = Array.from({ length: STOPS + 1 }, (_, i) => {
    const d = (i / STOPS) * rTot;
    return <stop key={i} offset={(i / STOPS).toFixed(4)} stopColor={rgba(pal(O.x + d, O.y).bg)} />;
  });

  return (
    <AbsoluteFill style={{ background: rgba(W0.bg), width: W, height: H, overflow: "hidden" }}>
      <svg width={W} height={H} viewBox={`0 ${top} ${W} ${H}`}>
        <defs>
          <radialGradient id="bgGrad" cx={O.x} cy={O.y} r={rTot} gradientUnits="userSpaceOnUse">
            {bgStops}
          </radialGradient>
          {/* fine static grain, only while a colour front moves: dithers the front so 8-bit
              video shows no steps (static, so it costs little bitrate); at rest the page is flat */}
          <filter id="grain" x="0" y="0" width="100%" height="100%">
            <feTurbulence type="fractalNoise" baseFrequency="0.85" numOctaves="2" seed={7} />
            <feColorMatrix type="saturate" values="0" />
          </filter>
          {clip ? (
            <clipPath id="fold">
              <circle cx={clip.x} cy={clip.y} r={clip.r} />
            </clipPath>
          ) : null}
        </defs>
        <rect y={top} width={W} height={H} fill="url(#bgGrad)" />
        {grainA > 0.002 ? <rect y={top} width={W} height={H} filter="url(#grain)" opacity={grainA} /> : null}
        {clip ? (
          <g clipPath="url(#fold)">
            <g transform={clip.tf}>{sceneEls}</g>
            <rect y={top} width={W} height={H} fill={rgba(P0.tile)} opacity={clip.tint} />
          </g>
        ) : !folding ? (
          sceneEls
        ) : null}
        {els}
        {finale}
        {clip ? <g transform={clip.tf}>{noteEls}</g> : noteEls}
      </svg>
      {withAudio ? <Audio src={staticFile("audio/mix.wav")} trimBefore={Math.round(skip * FPS)} volume={(f) => (skip ? Math.min(1, f / 8) : 1)} /> : null}
    </AbsoluteFill>
  );
};
