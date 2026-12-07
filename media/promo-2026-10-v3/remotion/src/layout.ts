import { em } from "./lib/measure";
import { Format, ICON, SIZE, SWATCHES } from "./theme";
import TL from "./timeline.json";
import ENV from "./voiceEnv.json";

// All positions for one format, derived from measured text so words keep their place
// when they travel between the spoken sentence, the note card and the list.

export type Kind = "filler" | "helper" | "keep";
export type Word = (typeof TL.words)[number] & { kind: Kind; to?: string; knot?: number };
export const WORDS = TL.words as Word[];

export type TextBox = { x: number; y: number; size: number }; // left x, baseline y

export const W_SPEECH = 600;
export const W_TITLE = 700; // "Just talk.", wordmark
export const W_CARD = 600; // card titles (titleMedium, SemiBold)
export const W_SUM = 450; // card previews (bodyMedium)
export const W_META = 500; // "Just now · 0:07" (labelMedium)
export const W_CAP = 700;
export const W_MSG = 500; // chat messages

/** A note card as the app draws it: title, preview, meta line, round play button on the right. */
export type CardSpec = { x: number; y: number; w: number; h: number; ts: number; ss: number; ms: number; pd: number; pad: number; r: number };
export const lerpSpec = (a: CardSpec, b: CardSpec, k: number): CardSpec => {
  const o = {} as CardSpec;
  (Object.keys(a) as (keyof CardSpec)[]).forEach((key) => (o[key] = a[key] + (b[key] - a[key]) * k));
  return o;
};
/** Scale a card about its centre (the search hit lifts a little). */
export const scaleSpec = (c: CardSpec, l: number): CardSpec => {
  const cx = c.x + c.w / 2;
  const cy = c.y + c.h / 2;
  return { x: cx - (c.w * l) / 2, y: cy - (c.h * l) / 2, w: c.w * l, h: c.h * l, ts: c.ts * l, ss: c.ss * l, ms: c.ms * l, pd: c.pd * l, pad: c.pad * l, r: c.r * l };
};
export const cardGeom = (c: CardSpec) => ({
  c,
  title: { x: c.x + c.pad, y: c.y + c.h * 0.37, size: c.ts } as TextBox,
  sum: { x: c.x + c.pad, y: c.y + c.h * 0.63, size: c.ss } as TextBox,
  meta: { x: c.x + c.pad, y: c.y + c.h * 0.85, size: c.ms } as TextBox,
  play: { cx: c.x + c.w - c.pad - c.pd / 2, cy: c.y + c.h / 2, d: c.pd },
});
export type CardGeom = ReturnType<typeof cardGeom>;

const spec = {
  "16x9": {
    speech: { size: 84, maxW: 1480, cy: 470 },
    justTalk: { size: 136, y: 520 },
    wave: { x0: 300, x1: 1620, y: 800, pitch: 12, bw: 6, maxH: 150 },
    caption: { size: 76, y: 200 },
    note: { x: 340, y: 430, w: 1240, h: 260, ts: 84, ss: 52, ms: 30, pd: 128, pad: 60, r: 48 },
    list: { x: 510, w: 900, top: 372, h: 132, gap: 22, ts: 40, ss: 28, ms: 21, pd: 64, pad: 34, r: 30 },
    pill: { cy: 290, w: 560, h: 80, size: 36 },
    icon: { cx: 960, cy: 600, s: 0.62 },
    swatch: { y: 902, d: 60, gap: 30 },
    chat: { x0: 450, x1: 1470, chip: { y: 290, h: 96, ts: 42, d: 68 }, user: { y: 455, size: 48 }, ai: { y: 650, size: 48, av: 80 }, seg: { cy: 870, w: 700, h: 104, size: 40 }, status: { y: 975, size: 32 } },
    end: { s: 0.5, word: 124, gap: 64, cy: 540 },
  },
  "9x16": {
    speech: { size: 84, maxW: 960, cy: 860 },
    justTalk: { size: 124, y: 900 },
    wave: { x0: 96, x1: 984, y: 1290, pitch: 12, bw: 6, maxH: 140 },
    caption: { size: 78, y: 440 },
    note: { x: 60, y: 820, w: 960, h: 300, ts: 76, ss: 46, ms: 30, pd: 120, pad: 52, r: 48 },
    list: { x: 70, w: 940, top: 760, h: 186, gap: 26, ts: 50, ss: 36, ms: 27, pd: 84, pad: 44, r: 40 },
    pill: { cy: 646, w: 680, h: 96, size: 42 },
    icon: { cx: 540, cy: 1010, s: 0.86 },
    swatch: { y: 1440, d: 76, gap: 32 },
    chat: { x0: 70, x1: 1010, chip: { y: 610, h: 96, ts: 42, d: 68 }, user: { y: 795, size: 46 }, ai: { y: 1010, size: 46, av: 76 }, seg: { cy: 1320, w: 760, h: 108, size: 42 }, status: { y: 1440, size: 34 } },
    end: { s: 0.62, word: 104, gap: 0, cy: 860 },
  },
} as const;

// Newest note first: the Groceries note made in this film lands at the top of the list.
export const CARDS = [
  { title: "Groceries", sum: "Eggs, bread and milk.", meta: "Just now · 0:07" },
  { title: "Project idea", sum: "Turn voice memos into a weekly plan.", meta: "Today · 1:12" },
  { title: "Call notes", sum: "Send the draft to Anna by Friday.", meta: "Yesterday · 0:38" },
  { title: "Podcast clip", sum: "Three ideas on deep work.", meta: "Imported · 4:12" },
];
export const GROCERY_SLOT = 0;
export const TITLE = CARDS[0].title;
export const SUMMARY = CARDS[0].sum;
export const META = CARDS[0].meta;
export const WORDMARK = "AI Voice Notes";
export const DURATION_LABEL = "0:07";
export const QUESTION = "What can I cook with this?";
export const ANSWER = ["French toast! You have", "eggs, bread and milk."];
export const STATUS = ["Runs on cloud models", "Runs on your phone, no internet"];

// ------------------------------------------------------------------ voice waveform
// The spoken take as a recorder timeline: one capsule bar per slice of the voice, height
// from the peak envelope in that slice, tagged with the word being spoken.
export type Bar = { x: number; t: number; h: number; word: number; kind: Kind; cx: number; seg: number };
const DV = TL.voice.end - TL.voice.offset;
export const VOICE_DUR = DV;

const buildBars = (w: { x0: number; x1: number; pitch: number; bw: number; maxH: number }) => {
  const N = Math.floor((w.x1 - w.x0) / w.pitch) + 1;
  const bars: Bar[] = [];
  for (let b = 0; b < N; b++) {
    const t = ((b + 0.5) / N) * DV;
    const i0 = Math.max(0, Math.floor((t - DV / N / 2) * 60));
    const i1 = Math.min(ENV.length - 1, Math.ceil((t + DV / N / 2) * 60));
    let a = 0;
    for (let i = i0; i <= i1; i++) a = Math.max(a, ENV[i]);
    let word = 0;
    WORDS.forEach((wd, i) => (wd.at <= t ? (word = i) : null));
    const h = w.bw + (w.maxH - w.bw) * Math.pow(Math.min(1, a / 0.9), 0.9);
    bars.push({ x: w.x0 + b * w.pitch, t, h, word, kind: WORDS[word].kind, cx: 0, seg: 0 });
  }
  // kept bars close ranks around the waveform's centre once the rest is gone
  const keep = bars.filter((b) => b.kind === "keep");
  const mid = (w.x0 + w.x1) / 2;
  keep.forEach((b, k) => (b.cx = mid + (k - (keep.length - 1) / 2) * w.pitch));
  // each word's segment centre (fillers fall as one piece)
  const segC: Record<number, number[]> = {};
  bars.forEach((b) => (segC[b.word] ??= []).push(b.x));
  bars.forEach((b) => (b.seg = segC[b.word].reduce((s, x) => s + x, 0) / segC[b.word].length));
  return bars;
};

export const glyphHalfW = (s: number) => ICON.outer * s;

export const buildLayout = (f: Format) => {
  const S = spec[f];
  const { W } = SIZE[f];
  const cx = W / 2;

  // --- spoken sentence: greedy wrap, centred lines
  const sz = S.speech.size;
  const sp = em(" ", W_SPEECH) * sz;
  const lines: number[][] = [[]];
  let lw = 0;
  WORDS.forEach((w, i) => {
    const ww = em(w.text, W_SPEECH) * sz;
    const cur = lines[lines.length - 1];
    if (cur.length && lw + sp + ww > S.speech.maxW) {
      lines.push([i]);
      lw = ww;
    } else {
      cur.push(i);
      lw += (cur.length > 1 ? sp : 0) + ww;
    }
  });
  const lh = sz * 1.3;
  const speech: TextBox[] = [];
  lines.forEach((ln, li) => {
    const text = ln.map((i) => WORDS[i].text).join(" ");
    const x0 = cx - (em(text, W_SPEECH) * sz) / 2;
    const y = S.speech.cy - ((lines.length - 1) * lh) / 2 + sz * 0.36 + li * lh;
    ln.forEach((i, k) => {
      const prefix = ln.slice(0, k).map((j) => WORDS[j].text).join(" ");
      speech[i] = { x: x0 + (k ? em(prefix + " ", W_SPEECH) * sz : 0), y, size: sz };
    });
  });

  // summary tokens (kept words) as offsets in em from the summary origin
  const keepTo = WORDS.filter((w) => w.kind === "keep").map((w) => w.to!);
  const sumTok: Record<number, number> = {};
  let k = 0;
  WORDS.forEach((w, i) => {
    if (w.kind !== "keep") return;
    const prefix = keepTo.slice(0, k).join(" ");
    sumTok[i] = k ? em(prefix + " ", W_SUM) : 0;
    k++;
  });

  // --- cards
  const C = S.list;
  const slot = (i: number): CardSpec => ({ x: C.x, y: C.top + i * (C.h + C.gap), w: C.w, h: C.h, ts: C.ts, ss: C.ss, ms: C.ms, pd: C.pd, pad: C.pad, r: C.r });
  const note: CardSpec = { ...S.note };

  // --- swatches
  const sw = S.swatch;
  const swatch = (i: number) => ({ cx: cx + (i - (SWATCHES.length - 1) / 2) * (sw.d + sw.gap), cy: sw.y, d: sw.d });

  // --- end lockup
  const E = S.end;
  const outer = ICON.outer * E.s;
  let endIcon: { cx: number; cy: number; s: number };
  let endWord: TextBox;
  const wmW = em(WORDMARK, W_TITLE) * E.word;
  if (f === "16x9") {
    const total = outer * 2 + E.gap + wmW;
    const x0 = cx - total / 2;
    endIcon = { cx: x0 + outer, cy: E.cy, s: E.s };
    endWord = { x: x0 + outer * 2 + E.gap, y: E.cy + E.word * 0.36, size: E.word };
  } else {
    endIcon = { cx, cy: E.cy, s: E.s };
    endWord = { x: cx - wmW / 2, y: E.cy + outer + 110 + E.word * 0.36, size: E.word };
  }

  // --- chat about the note: context chip, the question, the answer, the Cloud | Offline switch
  const CH = S.chat;
  const chH = CH.chip.h;
  const chTs = CH.chip.ts;
  const cpad = (chH - CH.chip.d) / 2;
  const chTitle: TextBox = { x: CH.x0 + cpad + CH.chip.d + 0.4 * chTs, y: CH.chip.y + 0.36 * chTs, size: chTs };
  const chDur: TextBox = { x: chTitle.x + em(TITLE, W_CARD) * chTs + 0.45 * chTs, y: chTitle.y, size: chTs * 0.85 };
  const chip = {
    x: CH.x0, y: CH.chip.y - chH / 2, w: chDur.x + em(DURATION_LABEL, W_META) * chDur.size + 0.8 * chTs - CH.x0, h: chH,
    mic: { cx: CH.x0 + cpad + CH.chip.d / 2, cy: CH.chip.y, d: CH.chip.d }, title: chTitle, dur: chDur,
  };
  const us = CH.user.size;
  const uw = em(QUESTION, W_MSG) * us + 1.4 * us;
  const uh = 1.25 * us + 0.9 * us;
  const user = { x: CH.x1 - uw, y: CH.user.y - uh / 2, w: uw, h: uh, r: 0.9 * us, text: { x: CH.x1 - uw + 0.7 * us, y: CH.user.y + 0.36 * us, size: us } as TextBox };
  const as = CH.ai.size;
  const alh = 1.32 * as;
  const ax = CH.x0 + CH.ai.av + 0.35 * as;
  const aw = Math.max(...ANSWER.map((l) => em(l, W_MSG) * as)) + 1.4 * as;
  const ah = (ANSWER.length - 1) * alh + 1.25 * as + 0.9 * as;
  const ay = CH.ai.y - ah / 2;
  const aiWords: (TextBox & { text: string })[] = [];
  ANSWER.forEach((line, li) => {
    const ws = line.split(" ");
    ws.forEach((wd, k) => aiWords.push({ text: wd, x: ax + 0.7 * as + (k ? em(ws.slice(0, k).join(" ") + " ", W_MSG) * as : 0), y: ay + 0.45 * as + 0.98 * as + li * alh, size: as }));
  });
  const ai = { x: ax, y: ay, w: aw, h: ah, r: 0.9 * as, size: as, words: aiWords, av: { cx: CH.x0 + CH.ai.av / 2, cy: ay + CH.ai.av / 2, d: CH.ai.av } };
  const seg = { ...CH.seg, cx: (CH.x0 + CH.x1) / 2 };
  const status = { ...CH.status, cx: (CH.x0 + CH.x1) / 2 };
  const chatBox = { cx: (CH.x0 + CH.x1) / 2, cy: (chip.y + ai.y + ai.h) / 2, hw: (CH.x1 - CH.x0) / 2, hh: (ai.y + ai.h - chip.y) / 2 };
  const chat = { chip, user, ai, seg, status, box: chatBox };

  return {
    f, S, speech, sumTok, slot, note, swatch, chat, bars: buildBars(S.wave),
    icon: S.icon, endIcon, endWord, wmW,
  };
};
export type Layout = ReturnType<typeof buildLayout>;
