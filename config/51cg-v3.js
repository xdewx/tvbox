const HOST = 'https://51cg1.com';
const MAX_ITEMS = 40;
const TIMEOUT_MS = 7000;

function safePath(path) {
  if (path === '/') return path;
  if (typeof path !== 'string' || path.length > 800) return '';
  if (/^\/\?s=[A-Za-z0-9._~%-]{1,750}$/.test(path)) return path;
  if (!/^\/(?:archives\/[A-Za-z0-9_-]+|category\/[A-Za-z0-9_-]+(?:\/[1-9][0-9]*)?|page\/[1-9][0-9]*)\/?$/.test(path)) return '';
  return path;
}

function request(path) {
  const safe = safePath(path);
  if (!safe) return '';
  try {
    const response = _http(HOST + safe, { timeout: TIMEOUT_MS, headers: { 'User-Agent': 'Mozilla/5.0' } });
    const html = response && typeof response.content === 'string' ? response.content : '';
    return html.length <= 2000000 ? html : '';
  } catch (_) {
    return '';
  }
}

function decode(value) {
  return String(value || '').replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;|&#x27;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&#(\d+);/g, (_, n) => String.fromCharCode(Number(n)));
}

function attr(tag, name) {
  const match = tag.match(new RegExp("\\b" + name + "\\s*=\\s*([\"'])([\\s\\S]*?)\\1", 'i'));
  return match ? decode(match[2].trim()) : '';
}

function cards(html) {
  const results = [];
  const articlePattern = /<article\b[^>]*>[\s\S]*?<\/article>/gi;
  let article;
  while ((article = articlePattern.exec(html)) && results.length < MAX_ITEMS) {
    const titleMatch = article[0].match(/<[^>]*class=["'][^"']*\bpost-card-title\b[^"']*["'][^>]*>([\s\S]*?)<\//i);
    const linkMatch = article[0].match(/<a\b[^>]*href=["']([^"']*\/archives\/[A-Za-z0-9_-]+\/?)["'][^>]*>/i);
    if (!titleMatch || !linkMatch) continue;
    const title = decode(titleMatch[1].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim());
    let href = decode(linkMatch[1]);
    if (href.indexOf(HOST) === 0) href = href.substring(HOST.length);
    const path = safePath(href);
    if (title && path) results.push({ vod_id: path, vod_name: title, vod_pic: '', vod_remarks: '' });
  }
  return results;
}

function hasPageLink(html, path) {
  const links = /<a\b[^>]*?\shref\s*=\s*(["'])([^"']*)\1/gi;
  let link;
  while ((link = links.exec(html))) {
    const href = link[2].replace(/\/?$/, '/');
    if (href === path || href === HOST + path) return true;
  }
  return false;
}

function listResult(html, page, nextPath) {
  const list = cards(html);
  let pagecount = !nextPath && list.length === MAX_ITEMS ? 999 : page;
  if (nextPath && list.length && page < 999 && hasPageLink(html, nextPath)) pagecount = page + 1;
  return JSON.stringify({ page, pagecount, limit: MAX_ITEMS, total: list.length, list });
}

function home() {
  const html = request('/');
  const classes = [];
  const seen = {};
  const matches = html.match(/<a\b[^>]*href=["'](\/category\/[A-Za-z0-9_-]+\/?)["'][^>]*>([\s\S]*?)<\/a>/gi) || [];
  matches.forEach(tag => {
    const id = safePath(attr(tag, 'href'));
    const name = decode(tag.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim());
    if (id && name && !seen[id] && classes.length < 30) { seen[id] = true; classes.push({ type_id: id, type_name: name }); }
  });
  classes.unshift({ type_id: '/', type_name: '全站' });
  return JSON.stringify({ class: classes, list: cards(html) });
}

function homeVod() { return listResult(request('/'), 1); }

function category(tid, pg) {
  const categoryPath = safePath(String(tid || ''));
  const page = Math.max(1, Math.min(999, parseInt(pg, 10) || 1));
  if (categoryPath !== '/' && !/^\/category\/[A-Za-z0-9_-]+\/?$/.test(categoryPath)) return JSON.stringify({ page, pagecount: 1, limit: MAX_ITEMS, total: 0, list: [] });
  const pagePrefix = categoryPath === '/' ? '/page/' : categoryPath.replace(/\/?$/, '/');
  const path = page === 1 ? categoryPath : pagePrefix + page + '/';
  return listResult(request(path), page, pagePrefix + (page + 1) + '/');
}

function detail(id) {
  const path = safePath(String(id || ''));
  if (!path || !path.startsWith('/archives/')) return JSON.stringify({ list: [] });
  const html = request(path);
  const playerTag = html.match(/<[^>]*class=["'][^"']*\bdplayer\b[^"']*["'][^>]*>/i);
  const configText = playerTag ? attr(playerTag[0], 'data-config') : '';
  if (!configText || configText.length > 100000) return JSON.stringify({ list: [] });
  let config;
  try { config = JSON.parse(configText); } catch (_) { return JSON.stringify({ list: [] }); }
  const media = config && config.video && config.video.url;
  if (typeof media !== 'string' || !/^https:\/\/[A-Za-z0-9.-]+(?::[0-9]+)?\/[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?$/i.test(media)) return JSON.stringify({ list: [] });
  const titleTag = html.match(/<[^>]*class=["'][^"']*\bpost-card-title\b[^"']*["'][^>]*>([\s\S]*?)<\//i);
  const title = titleTag ? decode(titleTag[1].replace(/<[^>]+>/g, ' ').trim()) : '视频';
  return JSON.stringify({ list: [{ vod_id: path, vod_name: title, vod_play_from: '51cg', vod_play_url: '播放$' + media }] });
}

function search(keyword) {
  const query = String(keyword || '').trim().slice(0, 80);
  if (!query) return JSON.stringify({ page: 1, pagecount: 1, limit: MAX_ITEMS, total: 0, list: [] });
  const encoded = encodeURIComponent(query).replace(/[!'()*]/g, char => '%' + char.charCodeAt(0).toString(16).toUpperCase());
  return listResult(request('/?s=' + encoded), 1);
}

function play(flag, id) {
  const media = String(id || '');
  if (!/^https:\/\/[A-Za-z0-9.-]+(?::[0-9]+)?\/[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?$/i.test(media)) return JSON.stringify({ parse: 0, url: '' });
  return JSON.stringify({ parse: 0, url: media });
}

export default { home, homeVod, category, detail, search, play };
