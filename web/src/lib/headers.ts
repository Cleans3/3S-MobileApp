// Headers the portal sets itself or the browser owns (fetch ignores or refuses them): the API page's Try it never lets a form field set them.
const BLOCKED = new Set([
  'authorization', 'cookie', 'host', 'origin', 'referer', 'user-agent', 'content-type', 'content-length', 'accept', 'accept-encoding',
  'connection', 'keep-alive', 'transfer-encoding', 'te', 'upgrade', 'via', 'date', 'expect', 'x-shelftap-client'
]);
const NAME_RE = /^[A-Za-z0-9-]{1,64}$/;

export function isBlockedHeader(name: string): boolean {
  const lower = name.toLowerCase();
  return BLOCKED.has(lower) || lower.startsWith('sec-') || lower.startsWith('proxy-') || !NAME_RE.test(name);
}
