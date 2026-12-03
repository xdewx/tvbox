const assert = require('assert');
const fs = require('fs');
const vm = require('vm');

const { pathToFileURL } = require('url');
const configUrl = pathToFileURL(__dirname + '/tvbox-51cg.json');
const { sites: [site] } = JSON.parse(fs.readFileSync(configUrl, 'utf8'));
assert.strictEqual(site.type, 3);
assert.strictEqual(site.api, './51cg-v3.js');
const source = fs.readFileSync(new URL(site.api, configUrl), 'utf8')
  .replace('export default {', 'globalThis.spider = {');
const calls = [];
function card(id, title = '公开测试条目') {
  return '<article><h2 class="post-card-title">' + title + '</h2><a href="/archives/' + id + '/"></a></article>';
}
const pages = {
  '/': '<a href="/category/demo/">示例分类</a>' + card('all-1') + '<a href="/page/2/">下一页</a>',
  '/page/2/': card('all-2'),
  '/category/demo/': card('demo-1') + '<a href="https://51cg1.com/category/demo/2/">下一页</a>',
  '/category/demo/2/': Array.from({ length: 40 }, (_, i) => card('demo-' + (i + 2))).join('')
    + '<a href="/category/other/3/">其他分类</a>'
    + '<a href="https://other.example.test/category/demo/3/">其他站点</a>'
    + '<a href="/category/demo/page/3/">旧路径</a>',
};
const detailHtml = '<div class="dplayer" data-config=\'{"video":{"url":"https://media.example.test/demo/index.m3u8"}}\'></div>';
const searchPages = {
  '音乐 现场': card('music-demo', '音乐 现场示例'),
  'qa-no-match-974bc2': '<html><body><main>无匹配条目</main></body></html>',
};
const context = { _http(url) {
  const { pathname: path, searchParams } = new URL(url);
  calls.push(url);
  if (path === '/' && searchParams.has('s')) return { content: searchPages[searchParams.get('s')] };
  return { content: path.startsWith('/archives/') ? detailHtml : pages[path] || '' };
} };
vm.runInNewContext(source, context);

const home = JSON.parse(context.spider.home(true));
assert.deepStrictEqual(home.list.map(item => item.vod_id), ['/archives/all-1/']);
function verifyPagination(label, firstPath, secondPath, idPrefix) {
  const entry = home.class.find(item => item.type_name === label);
  assert.ok(entry, '列表入口缺失 ' + label);
  calls.length = 0;
  const load = page => JSON.parse(context.spider.category(entry.type_id, String(page), true, {}));
  const first = load(1);
  assert.strictEqual(first.page, 1);
  assert.strictEqual(first.list[0].vod_id, '/archives/' + idPrefix + '-1/');
  assert.ok(first.pagecount > first.page, '第一页应允许继续加载');
  const second = load(first.page + 1);
  assert.strictEqual(second.page, 2);
  assert.strictEqual(second.list[0].vod_id, '/archives/' + idPrefix + '-2/');
  assert.strictEqual(second.pagecount, second.page);
  assert.deepStrictEqual(calls, [firstPath, secondPath].map(path => 'https://51cg1.com' + path));
}
verifyPagination('全站', '/', '/page/2/', 'all');
verifyPagination('示例分类', '/category/demo/', '/category/demo/2/', 'demo');
assert.strictEqual(site.searchable, 1);
assert.strictEqual(site.quickSearch, 1);
for (const quick of [false, true]) {
  calls.length = 0;
  const hits = JSON.parse(context.spider.search('音乐 现场', quick));
  assert.deepStrictEqual(hits.list.map(item => [item.vod_id, item.vod_name]), [
    ['/archives/music-demo/', '音乐 现场示例'],
  ]);
  const miss = JSON.parse(context.spider.search('qa-no-match-974bc2', quick));
  assert.deepStrictEqual(miss.list, []);
  assert.strictEqual(miss.total, 0);
  assert.deepStrictEqual(calls, [
    'https://51cg1.com/?s=%E9%9F%B3%E4%B9%90%20%E7%8E%B0%E5%9C%BA',
    'https://51cg1.com/?s=qa-no-match-974bc2',
  ]);
}
assert.strictEqual(JSON.parse(context.spider.detail('/archives/demo-1/')).list.length, 1);
