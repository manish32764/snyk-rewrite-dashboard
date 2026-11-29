import { Fragment, type ReactNode } from 'react';
import styles from './Markdown.module.css';

/** Inline: `code`, **bold**, *italic*. Text only - never interpreted as HTML. */
function inline(text: string, keyBase: string): ReactNode[] {
  const out: ReactNode[] = [];
  const re = /(`[^`]+`|\*\*[^*]+\*\*|\*[^*\s][^*]*\*)/g;
  let last = 0;
  let m: RegExpExecArray | null;
  let i = 0;
  while ((m = re.exec(text)) !== null) {
    if (m.index > last) out.push(text.slice(last, m.index));
    const t = m[0] ?? '';
    const k = `${keyBase}-${i++}`;
    if (t.startsWith('`')) out.push(<code key={k}>{t.slice(1, -1)}</code>);
    else if (t.startsWith('**')) out.push(<strong key={k}>{inline(t.slice(2, -2), k)}</strong>);
    else out.push(<em key={k}>{t.slice(1, -1)}</em>);
    last = m.index + t.length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

/** A list line: its indentation depth and whether its marker is a number. */
interface ListItem {
  text: string;
  depth: number;
  ordered: boolean;
}

interface ListNode {
  text: string;
  children: { ordered: boolean; items: ListNode[] } | null;
}

/** Turns flat, indented list lines into nested lists (a sub-bullet belongs to the item above it). */
function nest(items: ListItem[]): { ordered: boolean; items: ListNode[] } {
  const root = { ordered: items[0]?.ordered ?? false, items: [] as ListNode[] };
  const stack: { depth: number; list: { ordered: boolean; items: ListNode[] } }[] = [{ depth: items[0]?.depth ?? 0, list: root }];
  for (const it of items) {
    let top = stack[stack.length - 1]!;
    while (stack.length > 1 && it.depth < top.depth) {
      stack.pop();
      top = stack[stack.length - 1]!;
    }
    if (it.depth > top.depth) {
      const parent = top.list.items[top.list.items.length - 1];
      if (parent) {
        parent.children ??= { ordered: it.ordered, items: [] };
        stack.push({ depth: it.depth, list: parent.children });
        top = stack[stack.length - 1]!;
      }
    }
    top.list.items.push({ text: it.text, children: null });
  }
  return root;
}

function renderList(list: { ordered: boolean; items: ListNode[] }, key: string): ReactNode {
  const Tag = list.ordered ? 'ol' : 'ul';
  return (
    <Tag key={key}>
      {list.items.map((n, j) => (
        <li key={j}>
          {inline(n.text, `${key}-${j}`)}
          {n.children && renderList(n.children, `${key}-${j}-c`)}
        </li>
      ))}
    </Tag>
  );
}

type Block =
  | { kind: 'h'; level: number; text: string }
  | { kind: 'p'; text: string }
  | { kind: 'code'; text: string }
  | { kind: 'list'; items: ListItem[] }
  | { kind: 'table'; rows: string[][] };

function parse(md: string): Block[] {
  const lines = md.replace(/\r/g, '').split('\n');
  const at = (k: number) => lines[k] ?? '';
  const isItem = (l: string) => /^\s*([-*]|\d+[.)])\s+/.test(l);
  const blocks: Block[] = [];
  let i = 0;
  while (i < lines.length) {
    const line = at(i);
    if (line.trim().startsWith('```')) {
      const body: string[] = [];
      i++;
      while (i < lines.length && !at(i).trim().startsWith('```')) body.push(at(i++));
      i++;
      blocks.push({ kind: 'code', text: body.join('\n') });
      continue;
    }
    const h = /^(#{1,4})\s+(.*)$/.exec(line);
    if (h) {
      blocks.push({ kind: 'h', level: (h[1] ?? '#').length, text: h[2] ?? '' });
      i++;
      continue;
    }
    if (isItem(line)) {
      const items: ListItem[] = [];
      while (i < lines.length && (isItem(at(i)) || (/^\s{2,}\S/.test(at(i)) && items.length > 0))) {
        const l = at(i);
        const item = /^(\s*)([-*]|\d+[.)])\s+(.*)$/.exec(l);
        const lastItem = items[items.length - 1];
        if (item) {
          items.push({ text: item[3] ?? '', depth: Math.min(4, Math.floor((item[1] ?? '').length / 2)), ordered: /\d/.test(item[2] ?? '') });
        }
        else if (lastItem) lastItem.text += ` ${l.trim()}`;
        i++;
      }
      blocks.push({ kind: 'list', items });
      continue;
    }
    if (line.trim().startsWith('|')) {
      const rows: string[][] = [];
      while (i < lines.length && at(i).trim().startsWith('|')) {
        const cells = at(i).trim().replace(/^\||\|$/g, '').split('|').map((c) => c.trim());
        if (!cells.every((c) => /^:?-{2,}:?$/.test(c))) rows.push(cells);
        i++;
      }
      blocks.push({ kind: 'table', rows });
      continue;
    }
    if (!line.trim()) {
      i++;
      continue;
    }
    const para: string[] = [];
    while (i < lines.length && at(i).trim() && !/^(#{1,4}\s|```|\s*([-*]|\d+[.)])\s|\|)/.test(at(i))) para.push(at(i++).trim());
    blocks.push({ kind: 'p', text: para.join(' ') });
  }
  return blocks;
}

/** Renders the subset of Markdown an AI report uses, safely (React elements only). */
export function Markdown({ text }: { text: string }) {
  return (
    <div className={styles.md}>
      {parse(text).map((b, n) => {
        const k = `b${n}`;
        switch (b.kind) {
          case 'h': {
            const Tag = (b.level <= 2 ? 'h3' : 'h4') as 'h3' | 'h4';
            return <Tag key={k}>{inline(b.text, k)}</Tag>;
          }
          case 'code':
            return <pre key={k}>{b.text}</pre>;
          case 'list':
            return renderList(nest(b.items), k);
          case 'table':
            return (
              <div key={k} className={styles.tableWrap}>
                <table>
                  <tbody>
                    {b.rows.map((r, j) => (
                      <tr key={j}>
                        {r.map((c, x) => (j === 0 ? <th key={x}>{inline(c, `${k}-${j}-${x}`)}</th> : <td key={x}>{inline(c, `${k}-${j}-${x}`)}</td>))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            );
          default:
            return <p key={k}>{inline(b.text, k).map((x, j) => <Fragment key={j}>{x}</Fragment>)}</p>;
        }
      })}
    </div>
  );
}
