const assert = require('assert');
const fs = require('fs');
const vm = require('vm');

const source = fs.readFileSync(__dirname + '/51cg-v3.js', 'utf8')
  .replace('export default {', 'globalThis.spider = {');
const calls = [];
const html = '<article><h2 class="post-card-title">公开测试条目</h2><a href="/archives/demo-1/"></a></article>';
const detailHtml = '<div class="dplayer" data-config=\'{"video":{"url":"https://media.example.test/demo/index.m3u8"}}\'></div>';
const context = { calls, _http: url => { calls.push(url); return { content: url.includes('/archives/') ? detailHtml : html }; } };
vm.runInNewContext(source, context);

assert.strictEqual(JSON.parse(context.spider.home(false)).list.length, 1);
assert.strictEqual(JSON.parse(context.spider.search('公开 测试', false)).list.length, 1);
assert(calls[calls.length - 1].includes('/?s=%E5%85%AC%E5%BC%80%20%E6%B5%8B%E8%AF%95'));
context.spider.category('/category/demo/', '2', false, {});
assert(calls[calls.length - 1].endsWith('/category/demo/page/2/'));
assert.strictEqual(JSON.parse(context.spider.detail('/archives/demo-1/')).list.length, 1);
