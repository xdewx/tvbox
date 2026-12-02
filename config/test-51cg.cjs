const assert = require('assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const site = require('./tvbox-51cg.json').sites[0];
const script = path.basename(new URL(site.api).pathname);
const source = fs.readFileSync(path.join(__dirname, script), 'utf8')
  .replace('export default {', 'globalThis.spider = {');
const host = 'https://51cg1.com';
const calls = [];
const card = '<article><a href="/archives/demo-1/"><h2 class="post-card-title">测试条目</h2></a></article>';
const detail = '<div class="dplayer" data-config=\'{"video":{"url":"https://media.example.test/demo/index.m3u8"}}\'></div>';
const nav = '<nav class="sidebar"><a href="/category/demo/">分类 副标题</a></nav>' +
  '<nav class="navbar navbar-expand-md"><a href="/category/demo/"><div>分类</div></a>' +
  '<a href="https://51cg1.com/category/news">新闻</a><a href="/category/demo">重复</a>' +
  '<a href="https://elsewhere.test/category/no/">站外</a></nav>';
const pager = '<ul class="page-navigator"><li class="active"><a href="/category/demo/">1</a></li>' +
  '<li><a href="/category/demo/12/">12</a></li><li class="next"><a href="/category/demo/2/">下一页</a></li></ul>';
const searchPath = '/search/%E5%85%AC%E5%BC%80%20%E6%B5%8B%E8%AF%95/';
const pages = new Map([
  ['/', nav + card + '<a href="/category/footer/">正文链接</a>'],
  ['/category/demo/', card + pager],
  ['/category/demo/2/', card + pager],
  ['/category/demo/12/', card],
  [searchPath, card],
  ['/archives/demo-1/', detail],
]);
const context = { _http(url) {
  assert(url.startsWith(host + '/'));
  const target = url.slice(host.length);
  calls.push(target);
  return { content: pages.get(target) || '' };
} };
vm.runInNewContext(source, context);
const spider = context.spider;
const home = JSON.parse(spider.home(false));
assert.deepStrictEqual(home.class, [
  { type_id: '/category/demo/', type_name: '分类' },
  { type_id: '/category/news/', type_name: '新闻' },
]);
assert.strictEqual(home.list.length, 1);
assert.strictEqual(JSON.parse(spider.category('/category/demo/', '1', false, {})).pagecount, 12);
const second = JSON.parse(spider.category('/category/demo', '2', false, {}));
assert.strictEqual(second.list.length, 1);
assert.strictEqual(second.page, 2);
assert.strictEqual(calls.at(-1), '/category/demo/2/');
assert.strictEqual(JSON.parse(spider.category('/category/demo/', '12')).pagecount, 12);
const beforeInvalid = calls.length;
assert.strictEqual(JSON.parse(spider.category('/category/demo/2/', '2')).list.length, 0);
assert.strictEqual(JSON.parse(spider.search('  ', true)).list.length, 0);
assert.strictEqual(calls.length, beforeInvalid);
for (const quick of [true, false]) {
  assert.strictEqual(JSON.parse(spider.search('公开 测试', quick)).list.length, 1);
  assert.strictEqual(calls.at(-1), searchPath);
}
assert.strictEqual(JSON.parse(spider.search('no-match', false)).list.length, 0);
assert.strictEqual(calls.at(-1), '/search/no-match/');
assert.strictEqual(JSON.parse(spider.detail('/archives/demo-1/')).list.length, 1);
assert.strictEqual(site.searchable, 1);
assert.strictEqual(site.quickSearch, 1);
