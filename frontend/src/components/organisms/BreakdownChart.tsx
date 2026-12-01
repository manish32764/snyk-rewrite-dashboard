import { useMemo } from 'react';
import type { Vulns } from '@/api/decisions';
import { EChart, type EChartClick, type EChartOption } from '../molecules/EChart';
import { leafCount, type UNode } from './breakdownTree';

export type BreakdownView = 'tree-lr' | 'tree-tb' | 'radial' | 'sunburst' | 'treemap';

export const VIEWS: { key: BreakdownView; label: string }[] = [
  { key: 'tree-lr', label: 'Tree →' },
  { key: 'tree-tb', label: 'Tree ↓' },
  { key: 'radial', label: 'Radial' },
  { key: 'sunburst', label: 'Sunburst' },
  { key: 'treemap', label: 'Treemap' },
];

const SEV = { critical: '#d03b3b', high: '#ec835a', medium: '#fab219', low: '#8a9bb4' };
const BRAND = '#2a78d6';
const JAR_BY_DEPTH = ['#2f3a4c', '#3d4b63', '#5b6b84', '#7d8aa0', '#97a3b6'];
const FAMILY = ['#6b4fbb', '#6b4fbb', '#8a72cf', '#a08ad9', '#b7a6e3'];
const OWN = '#b4bccb';

const colorOf = (u: UNode) => (u.kind === 'FAMILY' ? FAMILY[u.depth] : u.kind === 'OWN' ? OWN : JAR_BY_DEPTH[u.depth]) ?? '#7d8aa0';
const labelOf = (u: UNode) => (u.kind === 'OWN' ? 'own' : u.name);

function tooltip(u: UNode, v: Vulns | null, version: string | null) {
  const name = `<b>${labelOf(u)}</b>${version ? ` <span style="color:#667080">${version}</span>` : ''}`;
  if (!v) return `${name}<br/><span style="color:#667080">not in this version</span>`;
  const chip = (k: keyof typeof SEV, s: string) => `<span style="display:inline-block;min-width:22px;margin-right:3px;padding:0 4px;border-radius:4px;background:${SEV[k]};color:#fff;text-align:center">${v[k]} ${s}</span>`;
  return `${name}<br/>Total <b>${v.total}</b> (own + brought in)<br/>${chip('critical', 'C')}${chip('high', 'H')}${chip('medium', 'M')}${chip('low', 'L')}`;
}

const RICH = {
  n: { color: '#1d2433', fontSize: 11.5 },
  nf: { color: '#6b4fbb', fontSize: 11.5, fontWeight: 600 },
  no: { color: '#8a93a3', fontSize: 11, fontStyle: 'italic' },
  na: { color: '#a6aebb', fontSize: 11 },
  t: { color: '#fff', backgroundColor: '#2f3a4c', borderRadius: 3, padding: [1, 4], fontWeight: 700, fontSize: 11 },
  tz: { color: '#667080', backgroundColor: '#fff', borderColor: '#cfd5df', borderWidth: 1, borderRadius: 3, padding: [0, 4], fontSize: 11 },
  critical: { color: '#fff', backgroundColor: SEV.critical, borderRadius: 3, padding: [1, 3], fontSize: 10, fontWeight: 600 },
  high: { color: '#fff', backgroundColor: SEV.high, borderRadius: 3, padding: [1, 3], fontSize: 10, fontWeight: 600 },
  medium: { color: '#4a3200', backgroundColor: SEV.medium, borderRadius: 3, padding: [1, 3], fontSize: 10, fontWeight: 600 },
  low: { color: '#fff', backgroundColor: SEV.low, borderRadius: 3, padding: [1, 3], fontSize: 10, fontWeight: 600 },
};

/** "name [total]" (plus C/H/M/L chips when split), as ECharts rich text. */
function richLabel(u: UNode, v: Vulns | null, split: boolean) {
  const nameStyle = !v ? 'na' : u.kind === 'FAMILY' ? 'nf' : u.kind === 'OWN' ? 'no' : 'n';
  const name = `{${nameStyle}|${labelOf(u).replace(/[{}|]/g, '')}}`;
  if (!v) return name;
  const total = v.total > 0 ? `{t|${v.total}}` : `{tz|0}`;
  const chips = split ? (['critical', 'high', 'medium', 'low'] as const).filter((k) => v[k] > 0).map((k) => `{${k}|${v[k]}}`).join(' ') : '';
  return `${name} ${total}${chips ? ` ${chips}` : ''}`;
}

interface Built {
  [k: string]: unknown;
  name: string;
  key: string;
  children?: Built[];
}

/**
 * One version's breakdown drawn by ECharts. The tree views draw the merged tree of all compared versions (absent jars as
 * hollow ghosts), so the same jar sits in the same place in every chart. Sunburst and treemap size each jar by its
 * vulnerabilities (only what is present). Clicking a node reports its key; `path` lights up a root-to-node path.
 */
export function BreakdownChart({
  root,
  vi,
  version,
  view,
  scaleMax,
  path,
  split,
  onSelect,
}: {
  root: UNode;
  vi: number;
  version: string;
  view: BreakdownView;
  scaleMax: number;
  path: Set<string>;
  split: boolean;
  onSelect: (key: string | null) => void;
}) {
  const option = useMemo<EChartOption>(() => {
    const selecting = path.size > 0;
    const tree = view.startsWith('tree') || view === 'radial';

    const build = (u: UNode): Built | null => {
      const v = u.per[vi] ?? null;
      if (!tree && (!v || v.total === 0)) return null;
      const on = path.has(u.key);
      const dim = selecting && !on ? 0.3 : 1;
      const kids = u.children.map(build).filter((x): x is Built => x !== null);
      const base: Built = { name: labelOf(u), key: u.key, tip: tooltip(u, v, u.versions[vi] ?? (u.depth === 0 ? version : null)) };
      if (tree) {
        const size = v ? 8 + 18 * Math.sqrt(scaleMax > 0 ? v.total / scaleMax : 0) : 6;
        Object.assign(base, {
          value: v?.total ?? 0,
          symbolSize: size,
          itemStyle: v
            ? { color: v.total > 0 ? colorOf(u) : '#fff', borderColor: on ? BRAND : v.total > 0 ? '#fff' : '#b8c1cf', borderWidth: on ? 3 : 1, opacity: dim }
            : { color: '#fff', borderColor: '#c9d0db', borderType: 'dashed', borderWidth: 1, opacity: dim },
          lineStyle: { color: on ? BRAND : v ? '#b8c1cf' : '#dde2ea', width: on ? 2.6 : 1.2, type: v ? 'solid' : 'dashed', opacity: dim },
          // radial: only end jars are labelled (inner rings get crowded); hover shows every node
          label: { formatter: richLabel(u, v, split), rich: RICH, opacity: dim, show: !(view === 'radial' && kids.length > 0 && u.depth > 0) },
        });
      } else {
        Object.assign(base, {
          itemStyle: { color: colorOf(u), borderColor: on ? BRAND : '#fff', borderWidth: on ? 3 : 1, opacity: dim },
          label: { opacity: dim },
        });
        if (kids.length === 0) base.value = v!.total;
      }
      if (kids.length > 0) base.children = kids;
      return base;
    };

    const data = build(root);
    const tooltipOpt = { trigger: 'item', confine: true, formatter: (p: { data?: { tip?: string } }) => p.data?.tip ?? '' };

    if (tree) {
      const lr = view === 'tree-lr';
      const radial = view === 'radial';
      return {
        tooltip: tooltipOpt,
        series: [
          {
            type: 'tree',
            data: [data],
            layout: radial ? 'radial' : 'orthogonal',
            orient: lr ? 'LR' : 'TB',
            top: radial ? '14%' : lr ? 20 : 50,
            bottom: radial ? '14%' : lr ? 20 : 170,
            left: radial ? '14%' : lr ? 70 : 30,
            right: radial ? '14%' : lr ? 260 : 30,
            roam: true,
            expandAndCollapse: false,
            initialTreeDepth: -1,
            symbol: 'circle',
            animationDuration: 250,
            animationDurationUpdate: 250,
            emphasis: { disabled: true },
            label: radial ? { fontSize: 11 } : lr ? { position: 'top', distance: 6 } : { position: 'right', distance: 6 },
            leaves: {
              label: radial ? { fontSize: 11 } : lr ? { position: 'right', verticalAlign: 'middle', align: 'left' } : { position: 'bottom', rotate: -90, verticalAlign: 'middle', align: 'left', distance: 6 },
            },
            lineStyle: { curveness: 0.5 },
          },
        ],
      };
    }
    if (view === 'sunburst') {
      return {
        tooltip: tooltipOpt,
        series: [
          {
            type: 'sunburst',
            data: data?.children ?? [],
            radius: ['12%', '95%'],
            sort: undefined,
            nodeClick: false,
            emphasis: { focus: 'ancestor' },
            label: { rotate: 'radial', fontSize: 10.5, color: '#fff', minAngle: 6, formatter: (p: { name: string; value: number }) => `${p.name} ${p.value}` },
            itemStyle: { borderColor: '#fff', borderWidth: 1 },
          },
        ],
        graphic: undefined,
      };
    }
    return {
      tooltip: tooltipOpt,
      series: [
        {
          type: 'treemap',
          data: data?.children ?? [],
          top: 4,
          left: 4,
          right: 4,
          bottom: 4,
          roam: false,
          nodeClick: false,
          breadcrumb: { show: false },
          upperLabel: { show: true, height: 20, color: '#fff', fontSize: 11, formatter: (p: { name: string; value: number }) => `${p.name}  ${p.value}` },
          label: { fontSize: 11, formatter: (p: { name: string; value: number }) => `${p.name}\n${p.value}` },
          itemStyle: { borderColor: '#fff', borderWidth: 1, gapWidth: 2 },
          levels: [{ itemStyle: { borderWidth: 3, gapWidth: 3 } }, { itemStyle: { gapWidth: 2 } }, { itemStyle: { gapWidth: 1 } }],
        },
      ],
    };
  }, [root, vi, version, view, scaleMax, path, split]);

  const onClick = (e: EChartClick) => {
    const key = (e.data as { key?: string } | undefined)?.key;
    onSelect(key ?? null);
  };

  // Left-to-right and top-down trees grow with the number of end jars; the chart box grows with them and scrolls.
  const leaves = leafCount(root);
  const style =
    view === 'tree-lr'
      ? { height: Math.max(420, leaves * 24 + 40), minWidth: 760 }
      : view === 'tree-tb'
        ? { width: Math.max(760, leaves * 26 + 60), height: '100%', minHeight: 560 }
        : { width: '100%', height: '100%', minHeight: 460 };
  return (
    <div style={style}>
      <EChart key={view} option={option} onClick={onClick} />
    </div>
  );
}

