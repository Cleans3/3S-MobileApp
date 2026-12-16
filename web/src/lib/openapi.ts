import { isBlockedHeader } from './headers';

// Reads the OpenAPI document the server generates (GET /api/docs/openapi.json) into what the API page shows.
// Pure functions only, so the grouping, $ref resolving and request building are unit-tested without a DOM.

export const HTTP_METHODS = ['get', 'put', 'post', 'delete', 'patch'] as const;
export type Method = 'GET' | 'PUT' | 'POST' | 'DELETE' | 'PATCH';

export interface Schema {
  $ref?: string;
  type?: string | string[];
  format?: string;
  description?: string;
  enum?: unknown[];
  properties?: Record<string, Schema>;
  required?: string[];
  items?: Schema;
  allOf?: Schema[];
  oneOf?: Schema[];
  anyOf?: Schema[];
}

export interface ParamDef {
  name: string;
  in: string;
  required?: boolean;
  description?: string;
  schema?: Schema;
}

interface MediaMap {
  [mediaType: string]: { schema?: Schema } | undefined;
}

interface RawOperation {
  tags?: string[];
  summary?: string;
  description?: string;
  operationId?: string;
  deprecated?: boolean;
  parameters?: ParamDef[];
  requestBody?: { required?: boolean; content?: MediaMap };
  responses?: Record<string, { description?: string; content?: MediaMap } | undefined>;
  security?: Array<Record<string, string[]>>;
}

type PathItem = Partial<Record<(typeof HTTP_METHODS)[number], RawOperation>> & { parameters?: ParamDef[] };

export interface OpenApiDoc {
  info?: { title?: string; version?: string };
  paths?: Record<string, PathItem>;
  components?: { schemas?: Record<string, Schema> };
  security?: Array<Record<string, string[]>>;
}

export interface ResponseDef {
  code: string;
  description: string;
  schema: Schema | null;
}

export interface Operation {
  key: string;
  method: Method;
  path: string;
  summary: string;
  description: string;
  tag: string;
  deprecated: boolean;
  needsAuth: boolean;
  params: ParamDef[];
  body: Schema | null;
  bodyRequired: boolean;
  responses: ResponseDef[];
}

export interface Group {
  tag: string;
  ops: Operation[];
}

export interface FieldRow {
  name: string;
  type: string;
  required: boolean;
  description: string;
  depth: number;
}

const REF_PREFIX = '#/components/schemas/';
const MAX_DEPTH = 3;

function refName(ref: string): string {
  return ref.startsWith(REF_PREFIX) ? ref.slice(REF_PREFIX.length) : ref;
}

/** Follows a $ref chain to the schema it names. An unknown or cyclic ref resolves to an empty schema. */
export function resolveRef(doc: OpenApiDoc, schema: Schema | undefined): Schema {
  let current: Schema = schema ?? {};
  const seen = new Set<string>();
  while (current.$ref) {
    const name = refName(current.$ref);
    if (seen.has(name)) return {};
    seen.add(name);
    current = doc.components?.schemas?.[name] ?? {};
  }
  return current;
}

function jsonSchemaOf(content: MediaMap | undefined): Schema | null {
  if (!content) return null;
  const media = content['application/json'] ?? content['*/*'] ?? Object.values(content)[0];
  return media?.schema ?? null;
}

function firstSegment(path: string): string {
  return path.replace(/^\/api\/?/, '').split('/')[0] || 'api';
}

export function parseOperations(doc: OpenApiDoc): Operation[] {
  const ops: Operation[] = [];
  for (const [path, item] of Object.entries(doc.paths ?? {})) {
    for (const m of HTTP_METHODS) {
      const raw = item[m];
      if (!raw) continue;
      const own = raw.parameters ?? [];
      const inherited = (item.parameters ?? []).filter((p) => !own.some((o) => o.name === p.name && o.in === p.in));
      const method = m.toUpperCase() as Method;
      ops.push({
        key: `${method} ${path}`,
        method,
        path,
        summary: raw.summary ?? '',
        description: raw.description ?? '',
        tag: raw.tags?.[0] ?? firstSegment(path),
        deprecated: raw.deprecated === true,
        needsAuth: raw.security ? raw.security.length > 0 : (doc.security?.length ?? 0) > 0,
        params: [...inherited, ...own],
        body: jsonSchemaOf(raw.requestBody?.content),
        bodyRequired: raw.requestBody?.required === true,
        responses: Object.entries(raw.responses ?? {}).map(([code, r]) => ({
          code,
          description: r?.description ?? '',
          schema: jsonSchemaOf(r?.content)
        }))
      });
    }
  }
  return ops;
}

export function groupOperations(ops: Operation[]): Group[] {
  const byTag = new Map<string, Operation[]>();
  for (const op of ops) {
    byTag.set(op.tag, [...(byTag.get(op.tag) ?? []), op]);
  }
  return [...byTag.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([tag, list]) => ({
      tag,
      ops: [...list].sort((a, b) => a.path.localeCompare(b.path) || a.method.localeCompare(b.method))
    }));
}

/** Keeps the operations whose method, path, summary or tag contains every word of the query (case-insensitive). */
export function filterGroups(groups: Group[], query: string): Group[] {
  const words = query.toLowerCase().split(/\s+/).filter(Boolean);
  if (words.length === 0) return groups;
  return groups
    .map((g) => ({
      tag: g.tag,
      ops: g.ops.filter((op) => {
        const hay = `${op.method} ${op.path} ${op.summary} ${op.tag}`.toLowerCase();
        return words.every((w) => hay.includes(w));
      })
    }))
    .filter((g) => g.ops.length > 0);
}

export function typeLabel(schema: Schema | undefined): string {
  if (!schema) return 'any';
  if (schema.$ref) return refName(schema.$ref);
  if (schema.enum) return schema.enum.map(String).join(' | ');
  const union = schema.oneOf ?? schema.anyOf;
  if (union) return union.map(typeLabel).join(' | ');
  if (schema.allOf) return schema.allOf.map(typeLabel).join(' & ');
  const type = Array.isArray(schema.type) ? schema.type.filter((t) => t !== 'null').join(' | ') : schema.type;
  if (type === 'array') return `${typeLabel(schema.items)}[]`;
  if (!type) return schema.properties ? 'object' : 'any';
  return schema.format ? `${type} (${schema.format})` : type;
}

function propertiesOf(doc: OpenApiDoc, schema: Schema): { props: Record<string, Schema>; required: Set<string> } {
  const props: Record<string, Schema> = {};
  const required = new Set<string>();
  for (const part of [schema, ...(schema.allOf ?? []).map((s) => resolveRef(doc, s))]) {
    Object.assign(props, part.properties);
    part.required?.forEach((r) => required.add(r));
  }
  return { props, required };
}

/**
 * The fields of an object schema as flat rows (name, type, required), `$ref`s resolved. An array of objects shows the
 * object's fields. Nested objects are followed down to MAX_DEPTH levels; a schema that refers back to itself stops there.
 */
export function schemaRows(doc: OpenApiDoc, schema: Schema | null | undefined, depth = 0, path: string[] = []): FieldRow[] {
  if (!schema || depth >= MAX_DEPTH) return [];
  let node = resolveRef(doc, schema);
  if (node.type === 'array' && node.items) {
    return schemaRows(doc, node.items, depth, path);
  }
  const { props, required } = propertiesOf(doc, node);
  const rows: FieldRow[] = [];
  for (const [name, prop] of Object.entries(props)) {
    const resolved = resolveRef(doc, prop);
    rows.push({
      name,
      type: typeLabel(prop),
      required: required.has(name),
      description: prop.description ?? resolved.description ?? '',
      depth
    });
    const target = prop.$ref ?? (resolved.type === 'array' ? resolved.items?.$ref : undefined);
    if (target && path.includes(refName(target))) continue; // recursive type: stop
    const nextPath = target ? [...path, refName(target)] : path;
    rows.push(...schemaRows(doc, resolved.type === 'array' ? resolved.items : prop, depth + 1, nextPath));
  }
  return rows;
}

/** A starting JSON value for the Try-it body box: every property present, empty of content. */
export function exampleValue(doc: OpenApiDoc, schema: Schema | null | undefined, depth = 0): unknown {
  if (!schema || depth > MAX_DEPTH) return null;
  const node = resolveRef(doc, schema);
  if (node.enum && node.enum.length > 0) return node.enum[0];
  if (node.type === 'array') return depth >= MAX_DEPTH ? [] : [exampleValue(doc, node.items, depth + 1)];
  const { props } = propertiesOf(doc, node);
  if (Object.keys(props).length > 0) {
    return Object.fromEntries(Object.entries(props).map(([k, v]) => [k, exampleValue(doc, v, depth + 1)]));
  }
  const type = Array.isArray(node.type) ? node.type.find((t) => t !== 'null') : node.type;
  switch (type) {
    case 'string':
      return '';
    case 'integer':
    case 'number':
      return 0;
    case 'boolean':
      return false;
    case 'object':
      return {};
    default:
      return null;
  }
}

export type BuiltHeaders = { ok: true; headers: Record<string, string> } | { ok: false; missing: string };

/** The header parameters the Try it form may send: filled ones only, never a blocked name (Authorization, Cookie, ...). */
export function buildRequestHeaders(op: Operation, values: Record<string, string>): BuiltHeaders {
  const headers: Record<string, string> = {};
  for (const p of headerParams(op)) {
    const value = values[p.name]?.trim() ?? '';
    if (value) headers[p.name] = value;
    else if (p.required) return { ok: false, missing: p.name };
  }
  return { ok: true, headers };
}

/** Header parameters the form shows (the blocked ones stay in the spec table but get no input). */
export function headerParams(op: Operation): ParamDef[] {
  return op.params.filter((p) => p.in === 'header' && !isBlockedHeader(p.name));
}

export type BuiltRequest = { ok: true; url: string } | { ok: false; missing: string };

/** Fills the path parameters (URL-encoded) and appends the non-empty query parameters. */
export function buildRequestUrl(op: Operation, pathValues: Record<string, string>, queryValues: Record<string, string>): BuiltRequest {
  for (const p of op.params) {
    const value = (p.in === 'path' ? pathValues : queryValues)[p.name]?.trim() ?? '';
    if ((p.in === 'path' || (p.in === 'query' && p.required)) && !value) {
      return { ok: false, missing: p.name };
    }
  }
  const path = op.path.replace(/\{([^}]+)\}/g, (_, name: string) => encodeURIComponent(pathValues[name]?.trim() ?? ''));
  const query = new URLSearchParams();
  for (const p of op.params) {
    const value = queryValues[p.name]?.trim();
    if (p.in === 'query' && value) query.set(p.name, value);
  }
  const qs = query.toString();
  return { ok: true, url: qs ? `${path}?${qs}` : path };
}
