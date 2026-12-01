import * as echarts from 'echarts/core';
import { SunburstChart, TreeChart, TreemapChart } from 'echarts/charts';
import { TooltipComponent } from 'echarts/components';
import { SVGRenderer } from 'echarts/renderers';
import { useEffect, useRef } from 'react';

// Only the pieces we use, so the bundle stays small.
echarts.use([TreeChart, SunburstChart, TreemapChart, TooltipComponent, SVGRenderer]);

export type EChartOption = echarts.EChartsCoreOption;
export interface EChartClick {
  data?: unknown;
  treePathInfo?: { name: string }[];
}

/** A thin ECharts wrapper: renders `option`, resizes with its box and reports clicks. */
export function EChart({ option, onClick, className }: { option: EChartOption; onClick?: (e: EChartClick) => void; className?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  const chart = useRef<echarts.ECharts | null>(null);
  const click = useRef(onClick);
  click.current = onClick;

  useEffect(() => {
    if (!ref.current) return;
    const c = echarts.init(ref.current, undefined, { renderer: 'svg' });
    chart.current = c;
    c.on('click', (e) => click.current?.(e as unknown as EChartClick));
    const ro = new ResizeObserver(() => c.resize());
    ro.observe(ref.current);
    return () => {
      ro.disconnect();
      c.dispose();
      chart.current = null;
    };
  }, []);

  useEffect(() => {
    chart.current?.setOption(option, { notMerge: true });
  }, [option]);

  return <div ref={ref} className={className} style={{ width: '100%', height: '100%' }} />;
}
