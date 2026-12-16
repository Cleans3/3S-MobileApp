import { describe, expect, it } from 'vitest';
import {
  buildRequestHeaders,
  buildRequestUrl,
  headerParams,
  exampleValue,
  filterGroups,
  groupOperations,
  parseOperations,
  resolveRef,
  schemaRows,
  typeLabel,
  type OpenApiDoc
} from './openapi';

const doc: OpenApiDoc = {
  security: [{ bearerJwt: [] }],
  paths: {
    '/api/titles': {
      get: {
        tags: ['title-controller'],
        summary: 'Search titles',
        parameters: [
          { name: 'q', in: 'query', schema: { type: 'string' } },
          { name: 'size', in: 'query', required: true, schema: { type: 'integer' } }
        ],
        responses: { '200': { description: 'OK', content: { '*/*': { schema: { $ref: '#/components/schemas/TitlePage' } } } } }
      },
      post: {
        tags: ['title-controller'],
        summary: 'Create title',
        requestBody: { required: true, content: { 'application/json': { schema: { $ref: '#/components/schemas/TitleInput' } } } },
        responses: { '201': { description: 'Created' } }
      }
    },
    '/api/titles/{id}': {
      parameters: [{ name: 'id', in: 'path', required: true, schema: { type: 'string', format: 'uuid' } }],
      delete: { summary: 'Delete title', responses: { '204': { description: 'No content' } } }
    },
    '/api/staff/login': {
      post: { tags: ['auth'], security: [], summary: 'Staff login', responses: { '200': { description: 'OK' } } }
    },
    '/api/policy': { get: { summary: 'Policy', responses: {} } }
  },
  components: {
    schemas: {
      TitleInput: {
        type: 'object',
        required: ['title'],
        properties: {
          title: { type: 'string', description: 'The title' },
          authors: { type: 'array', items: { type: 'string' } },
          kind: { type: 'string', enum: ['BOOK', 'DVD'] },
          publisher: { $ref: '#/components/schemas/Publisher' }
        }
      },
      Publisher: { type: 'object', properties: { name: { type: 'string' }, parent: { $ref: '#/components/schemas/Publisher' } } },
      TitlePage: { type: 'object', properties: { items: { type: 'array', items: { $ref: '#/components/schemas/TitleInput' } } } },
      Loop: { $ref: '#/components/schemas/Loop' }
    }
  }
};

describe('parseOperations and groupOperations', () => {
  const ops = parseOperations(doc);

  it('lists every method of every path', () => {
    expect(ops.map((o) => o.key).sort()).toEqual([
      'DELETE /api/titles/{id}',
      'GET /api/policy',
      'GET /api/titles',
      'POST /api/staff/login',
      'POST /api/titles'
    ]);
  });

  it('groups by tag and falls back to the first path segment after /api', () => {
    const groups = groupOperations(ops);
    expect(groups.map((g) => g.tag)).toEqual(['auth', 'policy', 'title-controller', 'titles']);
    expect(groups.find((g) => g.tag === 'title-controller')?.ops.map((o) => o.method)).toEqual(['GET', 'POST']);
    expect(groups.find((g) => g.tag === 'titles')?.ops[0]?.path).toBe('/api/titles/{id}');
  });

  it('reads auth from the global requirement unless the operation clears it', () => {
    expect(ops.find((o) => o.key === 'GET /api/titles')?.needsAuth).toBe(true);
    expect(ops.find((o) => o.key === 'POST /api/staff/login')?.needsAuth).toBe(false);
  });

  it('merges path-level parameters and picks the JSON body schema', () => {
    expect(ops.find((o) => o.method === 'DELETE')?.params.map((p) => p.name)).toEqual(['id']);
    const post = ops.find((o) => o.key === 'POST /api/titles');
    expect(post?.bodyRequired).toBe(true);
    expect(post?.body?.$ref).toBe('#/components/schemas/TitleInput');
    expect(ops.find((o) => o.key === 'GET /api/titles')?.responses[0]?.schema?.$ref).toBe('#/components/schemas/TitlePage');
  });
});

describe('filterGroups', () => {
  const groups = groupOperations(parseOperations(doc));

  it('matches every word against method, path, summary and tag', () => {
    expect(filterGroups(groups, 'post titles').flatMap((g) => g.ops.map((o) => o.key))).toEqual(['POST /api/titles']);
    expect(filterGroups(groups, 'login')[0]?.tag).toBe('auth');
    expect(filterGroups(groups, 'nothing-matches')).toEqual([]);
  });

  it('returns everything for a blank query', () => {
    expect(filterGroups(groups, '  ')).toBe(groups);
  });
});

describe('resolveRef and schemaRows', () => {
  it('resolves a ref and survives an unknown or cyclic one', () => {
    expect(resolveRef(doc, { $ref: '#/components/schemas/Publisher' }).type).toBe('object');
    expect(resolveRef(doc, { $ref: '#/components/schemas/Missing' })).toEqual({});
    expect(resolveRef(doc, { $ref: '#/components/schemas/Loop' })).toEqual({});
  });

  it('flattens the body: names, types, required, and nested refs one level and deeper', () => {
    const rows = schemaRows(doc, { $ref: '#/components/schemas/TitleInput' });
    expect(rows.slice(0, 4)).toEqual([
      { name: 'title', type: 'string', required: true, description: 'The title', depth: 0 },
      { name: 'authors', type: 'string[]', required: false, description: '', depth: 0 },
      { name: 'kind', type: 'BOOK | DVD', required: false, description: '', depth: 0 },
      { name: 'publisher', type: 'Publisher', required: false, description: '', depth: 0 }
    ]);
    expect(rows[4]).toMatchObject({ name: 'name', depth: 1 });
    expect(rows[5]).toMatchObject({ name: 'parent', type: 'Publisher', depth: 1 });
    expect(rows).toHaveLength(6); // Publisher.parent does not expand Publisher again
  });

  it('shows the item fields of an array of objects', () => {
    const rows = schemaRows(doc, { $ref: '#/components/schemas/TitlePage' });
    expect(rows[0]).toMatchObject({ name: 'items', type: 'TitleInput[]', depth: 0 });
    expect(rows[1]).toMatchObject({ name: 'title', depth: 1 });
  });

  it('labels types', () => {
    expect(typeLabel({ type: 'string', format: 'uuid' })).toBe('string (uuid)');
    expect(typeLabel({ type: ['string', 'null'] })).toBe('string');
    expect(typeLabel(undefined)).toBe('any');
  });
});

describe('exampleValue', () => {
  it('fills every property with an empty value of its type', () => {
    expect(exampleValue(doc, { $ref: '#/components/schemas/TitleInput' })).toMatchObject({
      title: '',
      authors: [''],
      kind: 'BOOK',
      publisher: { name: '', parent: { name: '' } }
    });
  });
});

describe('header parameters', () => {
  const withHeaders = parseOperations({
    paths: {
      '/api/desk/loans': {
        post: {
          parameters: [
            { name: 'Idempotency-Key', in: 'header', required: true, schema: { type: 'string' } },
            { name: 'Authorization', in: 'header', schema: { type: 'string' } },
            { name: 'cookie', in: 'header', schema: { type: 'string' } },
            { name: 'X-Trace', in: 'header', schema: { type: 'string' } },
            { name: 'Accept-Encoding', in: 'header', schema: { type: 'string' } },
            { name: 'Sec-Fetch-Mode', in: 'header', schema: { type: 'string' } }
          ],
          responses: {}
        }
      }
    }
  })[0]!;

  it('offers every header except the ones the portal owns', () => {
    expect(headerParams(withHeaders).map((p) => p.name)).toEqual(['Idempotency-Key', 'X-Trace']);
  });

  it('sends filled values only and names a missing required one', () => {
    expect(buildRequestHeaders(withHeaders, { 'Idempotency-Key': ' k-1 ', 'X-Trace': '  ' })).toEqual({ ok: true, headers: { 'Idempotency-Key': 'k-1' } });
    expect(buildRequestHeaders(withHeaders, {})).toEqual({ ok: false, missing: 'Idempotency-Key' });
  });

  it('never passes Authorization or Cookie even if a value is supplied for them', () => {
    const res = buildRequestHeaders(withHeaders, { 'Idempotency-Key': 'k', Authorization: 'Bearer x', cookie: 'a=b' });
    expect(res).toEqual({ ok: true, headers: { 'Idempotency-Key': 'k' } });
  });
});

describe('buildRequestUrl', () => {
  const ops = parseOperations(doc);
  const search = ops.find((o) => o.key === 'GET /api/titles')!;
  const del = ops.find((o) => o.method === 'DELETE')!;

  it('encodes path values and keeps only filled query values', () => {
    expect(buildRequestUrl(del, { id: ' a/b ' }, {})).toEqual({ ok: true, url: '/api/titles/a%2Fb' });
    expect(buildRequestUrl(search, {}, { q: 'a b', size: '5' })).toEqual({ ok: true, url: '/api/titles?q=a+b&size=5' });
  });

  it('names the first missing required value', () => {
    expect(buildRequestUrl(del, {}, {})).toEqual({ ok: false, missing: 'id' });
    expect(buildRequestUrl(search, {}, { q: 'x' })).toEqual({ ok: false, missing: 'size' });
  });
});
