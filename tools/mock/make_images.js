// Draws made-up trivia screens in a pixel-art sumo style, for the picture reading tests.
// Usage: node make_images.js FONT_DIR OUT_DIR [fresh]
//   fresh: other questions, fonts and sizes than the ones the reader was tuned on.
//   FONT_DIR holds unpacked @fontsource packages (handjet, rubik-pixels, rubik, heebo, secular-one, miriam-libre).
// Not made from the real game: these are guesses about its style until real screenshots are available.
const { chromium } = require('playwright');
const fs = require('fs');
const [, , FONTS, OUT, SET] = process.argv;
const FRESH = SET === 'fresh';
const font = (pkg, w) => 'data:font/woff2;base64,' + fs.readFileSync(`${FONTS}/${pkg}/package/files/${pkg}-hebrew-${w}-normal.woff2`).toString('base64');
const latin = (pkg, w) => 'data:font/woff2;base64,' + fs.readFileSync(`${FONTS}/${pkg}/package/files/${pkg}-latin-${w}-normal.woff2`).toString('base64');

// px: height of a letter cell in "big pixels" when a normal font is rasterized small and enlarged; 0 = a real pixel font.
const FACES = FRESH ? [
  { name: 'noto13', pkg: 'noto-sans-hebrew', w: 700, px: 13 }, { name: 'varela15', pkg: 'varela-round', w: 400, px: 15 },
  { name: 'handjet4', pkg: 'handjet', w: 400, px: 0 }, { name: 'karantina20', pkg: 'karantina', w: 700, px: 20 },
  { name: 'heebo18', pkg: 'heebo', w: 800, px: 18 }, { name: 'freesans14', file: '/usr/share/fonts/truetype/freefont/FreeSansBold.ttf', px: 14 },
  { name: 'secular13', pkg: 'secular-one', w: 400, px: 13 }, { name: 'rubik20', pkg: 'rubik', w: 800, px: 20 },
] : [
  { name: 'handjet', pkg: 'handjet', w: 700, px: 0 }, { name: 'rubikpixels', pkg: 'rubik-pixels', w: 400, px: 0 },
  { name: 'unifont', file: '/usr/share/fonts/opentype/unifont/unifont.otf', px: 0 },
  { name: 'rubik16', pkg: 'rubik', w: 700, px: 16 }, { name: 'heebo14', pkg: 'heebo', w: 700, px: 14 },
  { name: 'secular18', pkg: 'secular-one', w: 400, px: 18 }, { name: 'miriam16', pkg: 'miriam-libre', w: 700, px: 16 },
  { name: 'rubik12', pkg: 'rubik', w: 700, px: 13 },
];
const THEMES = [
  { bg: '#8ecae6', box: '#fff7e0', ink: '#2b1d0e', edge: '#5a3a1a' }, { bg: '#1d1b3a', box: null, ink: '#ffffff', edge: '#000000', outline: true },
  { bg: '#d9a066', box: '#8f563b', ink: '#fbf2c0', edge: '#45283c' }, { bg: '#99e550', box: '#ac3232', ink: '#fbf236', edge: '#222034' },
  { bg: '#5fcde4', box: '#eec39a', ink: '#222034', edge: '#663931', dither: true }, { bg: '#222034', box: '#323c39', ink: '#99e550', edge: '#000000' },
  { bg: '#fbf2e6', box: '#ffffff', ink: '#d95763', edge: '#d95763' }, { bg: '#76428a', box: '#cbdbfc', ink: '#3f3f74', edge: '#222034', shadow: true },
];
const Q = fs.readFileSync(`${__dirname}/${FRESH ? 'image_questions_fresh' : 'image_questions'}.txt`, 'utf8').split('\n').filter((l) => l.trim() && !l.startsWith('#'));

const html = (q, face, t, i) => `<!DOCTYPE html><html dir="rtl"><meta charset="utf-8"><style>
@font-face{font-family:q;src:url(${face.file ? 'data:font/ttf;base64,' + fs.readFileSync(face.file).toString('base64') : font(face.pkg, face.w)});unicode-range:U+0590-05FF,U+0020-002F}
${face.file ? '' : `@font-face{font-family:q;src:url(${latin(face.pkg, face.w)});unicode-range:U+0030-007E}`}
*{box-sizing:border-box}body{margin:0;width:384px;height:720px;overflow:hidden;background:${t.bg};font-family:q;color:${t.ink};text-align:center;position:relative}
.bar{display:flex;justify-content:space-between;padding:10px 14px;font-size:18px;color:#fff;background:#000a}
.q{margin:${10 + (i % 3) * 14}px 12px;padding:14px 10px;${t.box ? `background:${t.box};border:4px solid ${t.edge};` : ''}}
canvas{image-rendering:pixelated}#arena{display:block;margin:6px auto}
.in{display:flex;margin:12px;gap:8px}.in input{flex:1;min-width:0;font:20px q;padding:10px;border:3px solid #000;text-align:right}.in button{font:20px q;padding:8px 14px;border:3px solid #000;background:#fbf236}
.belts{display:flex;justify-content:center;gap:6px;margin:10px}.belts i{width:34px;height:14px;border:2px solid #000}
</style><body>
<div class="bar"><span>גברי</span><span>סיבוב ${1 + (i % 7)}</span><span>0:${String(29 - (i * 7) % 28).padStart(2, '0')}</span><span>דני</span></div>
${i % 4 === 3 ? '<canvas id="arena" width="96" height="54" style="width:330px;height:186px"></canvas>' : ''}
<div class="q"><canvas id="q"></canvas></div>
${i % 4 === 3 ? '' : '<canvas id="arena" width="96" height="54" style="width:330px;height:186px"></canvas>'}
<div class="in"><input placeholder="התשובה שלך"><button>שלח</button></div>
<div class="belts">${['#fff', '#ffd54f', '#fb8c00', '#2e7d32', '#1565c0', '#6d4c41', '#111'].map((c) => `<i style="background:${c}"></i>`).join('')}</div>
<div style="font-size:17px;padding:6px">קריית גת · חגורה ירוקה</div>
<script>{
const face=${JSON.stringify(face)},t=${JSON.stringify(t)},text=${JSON.stringify(q)};
(async()=>{await document.fonts.load('20px q','אב');await document.fonts.load('20px q','12');await document.fonts.ready;
 const big=${(FRESH ? [22, 30, 26, 24, 34] : [24, 28, 21, 32])[i % (FRESH ? 5 : 4)]},c=document.getElementById('q'),x=c.getContext('2d'),wide=324;
 const cell=face.px||big, scale=face.px?big/face.px*1.15:1, W=Math.floor(wide/scale), dpr=face.px?1:2.8125;
 const set=()=>{x.font=cell+'px q';x.direction='rtl';x.textAlign='center';x.textBaseline='alphabetic'};set();
 const lines=[];let cur='';for(const w of text.split(' ')){const n=cur?cur+' '+w:w;if(cur&&x.measureText(n).width>W-6){lines.push(cur);cur=w}else cur=n}lines.push(cur);
 const lh=Math.ceil(cell*1.35),H=lh*lines.length+4;
 c.width=Math.round(W*dpr);c.height=Math.round(H*dpr);c.style.width=W*scale+'px';c.style.height=H*scale+'px';x.scale(dpr,dpr);set();
 lines.forEach((l,k)=>{const y=lh*k+Math.round(cell*1.02);
  if(t.outline){x.fillStyle=t.edge;for(const[a,b]of[[1,0],[-1,0],[0,1],[0,-1]])x.fillText(l,W/2+a,y+b)}
  if(t.shadow){x.fillStyle='#9badb7';x.fillText(l,W/2+1,y+1)}
  x.fillStyle=t.ink;x.fillText(l,W/2,y)});
 if(face.px){const d=x.getImageData(0,0,c.width,c.height);for(let p=3;p<d.data.length;p+=4)d.data[p]=d.data[p]>100?255:0;x.putImageData(d,0,0)}
 if(t.dither){const b=document.querySelector('.q');const n=document.createElement('canvas');n.width=n.height=4;const m=n.getContext('2d');m.fillStyle='${t.box}';m.fillRect(0,0,4,4);m.fillStyle='#d9a066';m.fillRect(0,0,1,1);m.fillRect(2,2,1,1);b.style.background='url('+n.toDataURL()+')';b.style.backgroundSize='12px';b.style.imageRendering='pixelated'}
 const a=document.getElementById('arena').getContext('2d');a.fillStyle='#639bff';a.fillRect(0,0,96,54);a.fillStyle='#fff';a.fillRect(10,6,18,4);a.fillRect(60,10,22,4);
 a.fillStyle='#d9a066';a.fillRect(8,40,80,12);a.fillStyle='#8f563b';a.fillRect(8,50,80,3);
 for(const[s,col]of[[26,'#1565c0'],[56,'#ac3232']]){a.fillStyle='#eec39a';a.fillRect(s,20,14,20);a.fillRect(s+3,12,8,8);a.fillStyle='#222034';a.fillRect(s+3,10,8,4);a.fillRect(s+4,15,2,2);a.fillRect(s+8,15,2,2);a.fillStyle=col;a.fillRect(s,32,14,4)}
 document.title='ready'})()
}</script></body></html>`;

(async () => {
  fs.mkdirSync(OUT, { recursive: true });
  const browser = await chromium.launch();
  const index = ['# file ; question ; category ; filters ; question box left,top,right,bottom ; answer box top'];
  await Promise.all([0, 1, 2, 3].map(async (lane) => {
    const page = await browser.newPage({ viewport: { width: 384, height: 720 }, deviceScaleFactor: 2.8125 });
    for (let i = lane; i < Q.length; i += 4) {
      const [q, cat, filters] = Q[i].split(';').map((s) => s.trim());
      await page.goto('about:blank');
      await page.setContent(html(q, FACES[i % FACES.length], THEMES[(i * (FRESH ? 5 : 3) + Math.floor(i / 8)) % THEMES.length], i));
      await page.waitForFunction(() => document.title === 'ready');
      const name = `${String(i + 1).padStart(2, '0')}-${FACES[i % FACES.length].name}.png`;
      await page.screenshot({ path: `${OUT}/${name}` });
      const b = await page.evaluate(() => { const r = document.querySelector('.q').getBoundingClientRect(); const n = document.querySelector('input').getBoundingClientRect(); return [r.left, r.top, r.right, r.bottom, n.top].map((v) => Math.round(v * 2.8125)); });
      index[i + 1] = `${name} ; ${q} ; ${cat} ; ${filters} ; ${b.slice(0, 4).join(',')} ; ${b[4]}`;
    }
  }));
  fs.writeFileSync(`${OUT}/index.txt`, index.join('\n') + '\n');
  await browser.close();
})();
