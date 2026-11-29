/**
 * Turns JVM internal notation into what a Java developer reads in an IDE:
 * `com.acme.Mapper#read(Ljava/lang/String;I)Ljava/util/List;` -> `Mapper.read(String, int): List`.
 */

export interface PrettySymbol {
  /** Simple class name incl. nesting, e.g. `PropertyNamingStrategy.PascalCaseStrategy`. */
  className: string;
  packageName: string;
  /** Member name; undefined for a class. `<init>` becomes the class's simple name. */
  member?: string;
  kind: 'class' | 'method' | 'constructor' | 'field';
  params?: string[];
  returnType?: string;
  /** One-line rendering, e.g. `BeanDescription.findJsonValueMethod(): AnnotatedMethod`. */
  text: string;
}

const PRIMITIVES: Record<string, string> = { B: 'byte', C: 'char', D: 'double', F: 'float', I: 'int', J: 'long', S: 'short', Z: 'boolean', V: 'void' };

function simpleName(binary: string): string {
  const afterPkg = binary.substring(binary.lastIndexOf('.') + 1);
  return afterPkg.replaceAll('$', '.');
}

/** Parses one field descriptor starting at `i`; returns the Java type and the next index. */
function readType(desc: string, i: number): [string, number] {
  let dims = 0;
  while (desc[i] === '[') {
    dims++;
    i++;
  }
  let type: string;
  if (desc[i] === 'L') {
    const end = desc.indexOf(';', i);
    type = simpleName(desc.substring(i + 1, end).replaceAll('/', '.'));
    i = end + 1;
  } else {
    type = PRIMITIVES[desc[i] ?? ''] ?? '?';
    i++;
  }
  return [type + '[]'.repeat(dims), i];
}

export function prettyType(descriptor: string): string {
  return readType(descriptor, 0)[0];
}

/** Accepts `owner#member+descriptor`, a plain binary class name, or anything else (returned unchanged). */
export function prettySymbol(symbol: string): PrettySymbol {
  const hash = symbol.indexOf('#');
  const owner = hash >= 0 ? symbol.substring(0, hash) : symbol;
  const packageName = owner.includes('.') ? owner.substring(0, owner.lastIndexOf('.')) : '';
  const className = simpleName(owner);
  if (hash < 0) {
    return { className, packageName, kind: 'class', text: className };
  }
  const rest = symbol.substring(hash + 1);
  const paren = rest.indexOf('(');
  if (paren < 0) {
    // field: name followed directly by its descriptor, e.g. nameLjava/lang/String;
    const m = /^([\w$]+?)((?:\[*)(?:[BCDFIJSZ]|L[^;]+;))$/.exec(rest);
    const field = m?.[1] ?? rest;
    const type = m?.[2] ? prettyType(m[2]) : undefined;
    return { className, packageName, member: field, kind: 'field', returnType: type, text: `${className}.${field}${type ? `: ${type}` : ''}` };
  }
  const name = rest.substring(0, paren);
  const close = rest.indexOf(')', paren);
  const params: string[] = [];
  let i = paren + 1;
  while (i < close) {
    const [t, next] = readType(rest, i);
    params.push(t);
    i = next;
  }
  const returnType = prettyType(rest.substring(close + 1));
  const ctor = name === '<init>';
  const shown = ctor ? className.substring(className.lastIndexOf('.') + 1) : name;
  return {
    className,
    packageName,
    member: shown,
    kind: ctor ? 'constructor' : 'method',
    params,
    returnType,
    text: ctor ? `new ${className}(${params.join(', ')})` : `${className}.${name}(${params.join(', ')}): ${returnType}`,
  };
}
