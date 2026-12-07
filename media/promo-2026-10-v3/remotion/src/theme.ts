// Formats, colour worlds and the icon geometry the film resolves into.

export const FPS = 60;
export const DURATION = 28;
export const FRAMES = Math.round(DURATION * FPS);

export type Format = "16x9" | "9x16";
export type Mode = "dark" | "light";
export const SIZE: Record<Format, { W: number; H: number }> = {
  "16x9": { W: 1920, H: 1080 },
  "9x16": { W: 1080, H: 1920 },
};

export type RGB = [number, number, number];
export type Pal = {
  bg: RGB; // page (colorScheme.background)
  glow: RGB; // unused soft light (kept for palette mixing)
  ink: RGB; // copy (onBackground)
  surface: RGB; // note cards (surfaceContainer)
  ring: RGB; // the voice line, the bars, the arriving ring (primary)
  tile: RGB; // the launcher icon's disc (the accent seed itself)
  on: RGB; // marks drawn on the icon disc (cream)
  text: RGB; // accented copy (primary, readable on bg)
  muted: RGB; // secondary copy (onSurfaceVariant)
  container: RGB; // selected card (primaryContainer)
  high: RGB; // play button, search field (surfaceContainerHighest)
};

const hex = (h: string): RGB => [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
export const mix = (a: RGB, b: RGB, k: number): RGB => [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k];
const CREAM = "#FEF7E8";
export const BRAND = "#C52C5E";

// Brand worlds = the app's hand-tuned schemes (app/.../ui/theme/Theme.kt).
const brand: Record<Mode, Pal> = {
  dark: { bg: hex("#1A1217"), glow: hex("#291D24"), ink: hex("#F5E9EC"), surface: hex("#291D24"), ring: hex("#FFB1C6"), tile: hex(BRAND), on: hex(CREAM), text: hex("#FFB1C6"), muted: hex("#D9C2CB"), container: hex("#6D2540"), high: hex("#3C2E36") },
  light: { bg: hex("#FFF9F3"), glow: hex("#FFFCF8"), ink: hex("#24191D"), surface: hex("#F7ECE9"), ring: hex(BRAND), tile: hex(BRAND), on: hex(CREAM), text: hex(BRAND), muted: hex("#4D3D43"), container: hex("#FBDCE6"), high: hex("#EDE0DF") },
};

// The other worlds are the app's accent presets run through the same formula as
// seededColorScheme() in app/.../ui/theme/AppColorSchemes.kt (preserveSeedTone = false).
const lin = (c: number) => { const v = c / 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
const lum = (c: RGB) => 0.2126 * lin(c[0]) + 0.7152 * lin(c[1]) + 0.0722 * lin(c[2]);
const ratio = (a: RGB, b: RGB) => (Math.max(lum(a), lum(b)) + 0.05) / (Math.min(lum(a), lum(b)) + 0.05);
const contrasting = (c: RGB, bg: RGB, target: number): RGB => {
  if (ratio(c, bg) >= target) return c;
  const end: RGB = ratio([0, 0, 0], bg) >= ratio([255, 255, 255], bg) ? [0, 0, 0] : [255, 255, 255];
  let lo = 0, hi = 1;
  for (let i = 0; i < 8; i++) { const m = (lo + hi) / 2; if (ratio(mix(c, end, m), bg) >= target) hi = m; else lo = m; }
  return mix(c, end, hi);
};
const hsl = (h: number, s: number, l: number): RGB => {
  const k = (n: number) => (n + h / 30) % 12;
  const a = s * Math.min(l, 1 - l);
  const f = (n: number) => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
  return [f(0) * 255, f(8) * 255, f(4) * 255];
};
const seeded = (seed: string, dark: boolean): Pal => {
  const [r, g, b] = hex(seed).map((x) => x / 255);
  const max = Math.max(r, g, b), min = Math.min(r, g, b), d = max - min;
  let h = d === 0 ? 0 : max === r ? 60 * (((g - b) / d) % 6) : max === g ? 60 * ((b - r) / d + 2) : 60 * ((r - g) / d + 4);
  if (h < 0) h += 360;
  const s = max === 0 ? 0 : d / max;
  const accent = (l: number) => hsl(h, s * 0.78, l);
  const surface = (l: number) => hsl(h, s * 0.1, l);
  const bg = surface(dark ? 0.08 : 0.97);
  const primary = contrasting(accent(dark ? 0.77 : 0.36), bg, 4.5);
  return { bg, glow: surface(dark ? 0.16 : 0.925), ink: surface(dark ? 0.93 : 0.11), surface: surface(dark ? 0.16 : 0.925), ring: primary, tile: hex(seed), on: hex(CREAM), text: primary, muted: surface(dark ? 0.76 : 0.32), container: accent(dark ? 0.23 : 0.9), high: surface(dark ? 0.24 : 0.87) };
};

// "In your colors": brand → Blue → Gold → Teal → brand (AppColor presets).
const PRESETS = ["#548ECD", "#D39E35", "#4AA59E"];
// The swatch row shown on screen (a subset of the app's colour sheet) and which swatch each
// sweep taps: blue, gold, teal, then back to the brand swatch.
export const SWATCHES = [BRAND, "#548ECD", "#D39E35", "#72A372", "#4AA59E", "#9875C8"];
export const SWEEP_TO = [1, 2, 4, 0];
export const WORLDS: Record<Mode, Pal[]> = {
  dark: [brand.dark, ...PRESETS.map((c) => seeded(c, true))],
  light: [brand.light, ...PRESETS.map((c) => seeded(c, false))],
};

export const rgba = (c: RGB, a = 1) => `rgba(${Math.round(c[0])},${Math.round(c[1])},${Math.round(c[2])},${a.toFixed(3)})`;
export const mixPal = (a: Pal, b: Pal, k: number): Pal => {
  const o = {} as Pal;
  (Object.keys(a) as (keyof Pal)[]).forEach((key) => (o[key] = mix(a[key], b[key], k)));
  return o;
};

// Sizing: the launcher disc has the footprint the old ring had (outer radius 312 of 1024 units).
// Bars: the five-bar voice glyph used on notes and cards (1024 units).
export const ICON = {
  R: 289,
  stroke: 46,
  outer: 312,
  bars: [
    { x: -141, h: 66 },
    { x: -70, h: 134 },
    { x: 0, h: 248 },
    { x: 70, h: 134 },
    { x: 141, h: 66 },
  ],
  barW: 36,
};

// The launcher mark (app/src/main/res/drawable/voice_notes_icon_mark.xml), 72-unit viewport,
// shown inside a circular adaptive-icon mask of diameter 72.
export const MARK = {
  capsule: "M21.75 11.5a5.75 5.75 0 0 1 5.75 5.75v9a5.75 5.75 0 0 1-11.5 0v-9a5.75 5.75 0 0 1 5.75-5.75z",
  cradle: "M12.5 24v2.5a9.25 9.25 0 0 0 18.5 0V24M21.75 35.75V39",
  sparkle: "M48 11.75C49.75 20.5 53 24 61.5 26C53 28 49.75 31.5 48 39.75C46.25 31.5 43 28 34.5 26C43 24 46.25 20.5 48 11.75z",
  micC: [21.75, 25.25] as const,
  sparkC: [48, 25.75] as const,
  // transcript lines: [x0, x1, y], round caps, width 6.5
  lines: [[13.75, 58.25, 46.5], [13.75, 43, 56.75]] as const,
  lineW: 6.5,
};

export const FONT = "Inter";
