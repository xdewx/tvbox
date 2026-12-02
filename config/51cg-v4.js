const HOST = 'https://51cg1.com';
const MAX_ITEMS = 40;
const TIMEOUT_MS = 7000;

function safePath(path) {
  if (path === '/') return path;
  if (typeof path !== 'string' || path.length > 800) return '';
  if (/^\/\?s=[A-Za-z0-9._~%-]{1,750}$/.test(path)) return path;
  if (/^\/search\/(?!\.{1,2}\/)(?:[A-Za-z0-9._~-]|%[0-9a-f]{2})+\/$/i.test(path)) return path;
  if (!/^\/(?:archives\/[A-Za-z0-9_-]+\/?|category\/[A-Za-z0-9_-]+(?:\/[1-9][0-9]*)?\/?)$/.test(path)) return '';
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

function sitePath(href) {
  return href.startsWith(HOST + '/') ? href.slice(HOST.length) : href;
}

function categoryId(href) {
  const path = sitePath(href);
  return /^\/category\/[A-Za-z0-9_-]+\/?$/.test(path) ? path.replace(/\/?$/, '/') : '';
}

function listResult(html, page, pagePrefix) {
  const list = cards(html);
  let pagecount = page;
  const pager = html.match(/<ul\b[^>]*class=["'][^"']*\bpage-navigator\b[^"']*["'][^>]*>([\s\S]*?)<\/ul>/i);
  if (pager && pagePrefix) {
    for (const tag of pager[1].match(/<a\b[^>]*>/gi) || []) {
      const href = sitePath(attr(tag, 'href'));
      if (!href.startsWith(pagePrefix)) continue;
      const number = href.slice(pagePrefix.length).match(/^([1-9]\d{0,5})\/?$/);
      if (number) pagecount = Math.max(pagecount, Number(number[1]));
    }
  }
  return JSON.stringify({ page, pagecount, limit: MAX_ITEMS, total: list.length, list });
}

function home() {
  const html = request('/');
  const classes = [];
  const seen = new Set();
  const navs = html.match(/<nav\b[^>]*>[\s\S]*?<\/nav>/gi) || [];
  // The desktop menu carries the original labels. Mobile shortcuts also contain subtitles.
  const desktop = navs.find(nav => attr(nav.slice(0, nav.indexOf('>') + 1), 'class').split(/\s+/).includes('navbar'));
  const links = /(<a\b[^>]*>)([\s\S]*?)<\/a>/gi;
  let link;
  const navigation = desktop || navs.join('');
  while ((link = links.exec(navigation))) {
    const id = categoryId(attr(link[1], 'href'));
    const name = decode(link[2].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim());
    if (!id || !name || seen.has(id)) continue;
    seen.add(id);
    classes.push({ type_id: id, type_name: name });
  }
  return JSON.stringify({ class: classes, list: cards(html) });
}

function homeVod() { return listResult(request('/'), 1, '/page/'); }

function category(tid, pg) {
  const path = categoryId(String(tid || ''));
  const page = /^[1-9]\d{0,5}$/.test(String(pg)) ? Number(pg) : 1;
  if (!path) return listResult('', page);
  return listResult(request(page === 1 ? path : path + page + '/'), page, path);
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
  const query = Array.from(String(keyword || '').trim()).slice(0, 80).join('');
  if (!query) return listResult('', 1);
  const encoded = encodeURIComponent(query).replace(/[!'()*]/g, char => '%' + char.charCodeAt(0).toString(16).toUpperCase());
  // Keep dots and slashes that would change a path segment in the query form.
  const path = /^\.{1,2}$/.test(query) || /[\/\\]/.test(query) ? '/?s=' + encoded : '/search/' + encoded + '/';
  return listResult(request(path), 1);
}

function play(flag, id) {
  const media = String(id || '');
  if (!/^https:\/\/[A-Za-z0-9.-]+(?::[0-9]+)?\/[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?$/i.test(media)) return JSON.stringify({ parse: 0, url: '' });
  return JSON.stringify({ parse: 0, url: media });
}

export default { home, homeVod, category, detail, search, play };
