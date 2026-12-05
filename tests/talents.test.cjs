'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const ui = path.join(__dirname, '../app/src/main/assets/ui');
const catalog = JSON.parse(fs.readFileSync(path.join(ui, 'talents-data.json'), 'utf8'));

async function openCatalog(active = false) {
  const context = vm.createContext({
    window:{Pulse:{talentClass:()=> 'Shaman', talentLevel:()=>29}},
    state:{characters:{selected:''}, talentChanges:{entries:[],unread:0}},
    Characters:{selected:()=>null}, tab:active ? 'talents' : 'worlds',
    fetch:async url=>{assert.equal(url,'talents-data.json');return {ok:true,json:async()=>catalog};},
    section:(title, subtitle)=>`<h2>${title}</h2><p>${subtitle}</p>`,
    choices:()=>'', name:String, classIcon:()=>'', number:String, timestamp:String,
    percent:new Intl.NumberFormat('ru-RU',{maximumFractionDigits:1}),
    escape:value=>String(value??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c])),
    freshness:()=>'', render:()=>{context.html=context.talents.screen(catalog.stats);}
  });
  vm.runInContext(fs.readFileSync(path.join(ui, 'talents.js'),'utf8')+'\nglobalThis.talents = Talents;', context);
  context.talents.load();
  await new Promise(resolve=>setImmediate(resolve));
  return context;
}

test('opens the bundled catalog offline and renders all classes, goals and levels', async()=>{
  const {talents}=await openCatalog();
  for(const name of Object.keys(catalog.classes)) {
    talents.action('talent-class',name);
    for(const goal of ['leveling','dungeons','raid','pvp']) {
      talents.action('talent-goal',goal);
      for(const level of [9,10,29,59,60]) {
        talents.action('talent-level',String(level));
        const html=talents.screen(catalog.stats);
        assert.ok(html.includes('talent-node'),`${name}/${goal}/${level}: missing tree`);
        assert.ok(!html.includes('Открываем каталог'),`${name}/${goal}/${level}: stuck loading`);
        assert.ok(!html.includes('undefined'),`${name}/${goal}/${level}: invalid content`);
      }
    }
  }
});

test('renders official rank descriptions and marks the English fallback only in tooltips',async()=>{
  const {talents}=await openCatalog();
  talents.action('talent-class','Shaman');
  talents.action('talent-goal','leveling');
  talents.action('talent-level','29');
  talents.action('talent-node','104750');
  const html=talents.screen(catalog.stats);
  assert.ok(html.includes('Оружия камнедробителя'));
  assert.ok(!html.includes('Рокбитера'));
  talents.action('talent-class','Mage');
  const node=catalog.classes.Mage.trees.flatMap(t=>t.nodes).find(n=>n.en==='Arctic Reach');
  talents.action('talent-node',String(node.id));
  assert.ok(talents.screen(catalog.stats).includes('Оригинал Wowhead'));
});

 test('finishes the initial tab render after loading the local asset',async()=>{
  const context=await openCatalog(true);
  assert.ok(context.html.includes('talent-node'));
  assert.ok(!context.html.includes('Открываем каталог'));
 });
