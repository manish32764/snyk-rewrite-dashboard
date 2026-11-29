export const BACKGROUNDS = [
  { id: 'sage', label: 'Sage', swatch: '#cfdcd3' },
  { id: 'mist', label: 'Mist blue', swatch: '#cdd6e2' },
  { id: 'stone', label: 'Stone gray', swatch: '#d5d3cf' },
  { id: 'paper', label: 'Warm paper', swatch: '#e2d9c4' },
] as const;

export type BackgroundId = (typeof BACKGROUNDS)[number]['id'];

const KEY = 'background-theme';

export function storedBackground(): BackgroundId {
  const value = localStorage.getItem(KEY);
  return BACKGROUNDS.some((b) => b.id === value) ? (value as BackgroundId) : 'sage';
}

/** Sets the theme on the document root and remembers it. Called before first render to avoid a flash. */
export function applyBackground(id: BackgroundId) {
  document.documentElement.dataset.bg = id;
  localStorage.setItem(KEY, id);
}
