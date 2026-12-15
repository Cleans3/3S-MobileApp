[
/* S01 */
{card:['01','ShelfTap khởi động','blue'],
 html:`<div class="eyebrow fade" id="eb" style="position:absolute;left:36px;top:110px">3S-MOBILEAPP · NFC SMART LIBRARY</div>
  <div class="big" style="position:absolute;left:36px;top:140px">${L('SHELFTAP')}</div>
  <div class="fade" id="desc" style="position:absolute;left:40px;top:300px;width:640px;font:600 22px/1.45 var(--sans);color:var(--ink)">Chạm sách để mượn. Chạm thẻ để đăng nhập. Server là nơi duy nhất quyết định.</div>
  ${wires([['M848 188L848 378','flow'],['M1048 188L848 378','flow'],['M848 378L1048 378','flow']])}
  ${IT.node('phone','Android',800,140,96,'nd-ph')}
  ${IT.node('chip','Java Card',1000,140,96,'nd-ch')}
  ${IT.node('server','Server',800,330,96,'nd-sv')}
  ${IT.node('db','PostgreSQL',1000,330,96,'nd-db')}
  <div class="full bios" id="bios" style="z-index:20">
   <div class="logo95">SHELFTAP<br>BIOS 1.0</div>
   <div class="ln" style="white-space:pre-wrap">ShelfTap POST — kiểm tra hệ thống...</div>
   <div class="ln" style="white-space:pre-wrap">Java Card applet  (card/) ........ <span class="ok">OK</span>  17 tests jCardSim</div>
   <div class="ln" style="white-space:pre-wrap">Server Spring Boot + PostgreSQL .. <span class="ok">OK</span></div>
   <div class="ln" style="white-space:pre-wrap">Android app Kotlin + Compose ..... <span class="ok">OK</span></div>
   <div class="ln" id="warn" style="white-space:pre-wrap">Desktop app JavaFX ............... <span style="color:var(--yellow)">CHƯA BẮT ĐẦU</span></div>
   <div class="ln" id="f1" style="margin-top:24px"><span class="hl">Nhấn F1 để vào bài</span><span class="caret"></span></div>
  </div>`,
 async run(r){
  const bios=r.querySelector('#bios'),lns=bios.querySelectorAll('.ln'),wr=r.querySelector('.wires');
  if(wr){wr.style.opacity='0';wr.style.transition='opacity .4s';}
  await W(300);
  for(let i=0;i<lns.length;i++){
   add(lns[i]);
   if(i===4){fx(lns[i],'shake');sfx('error');await W(700);}
   else{sfx('tick');await W(380);}
  }
  await W(250);
  await moveTo(r.querySelector('#f1 .hl'),.5,.5);
  await click();
  await W(250);
  add(bios,'crt');
  sfx('whoosh');
  await W(650);
  bios.style.display='none';
  await W(250);
  add(r.querySelector('#eb'));
  await dropLetters(r);
  await W(550);
  add(r.querySelector('#desc'));
  sfx('pop');
  await W(450);
  if(wr)wr.style.opacity='1';
  await seq(r.querySelectorAll('.itn'),220,'pop');
  await W(350);
  const ph=r.querySelector('#nd-ph'),ch=r.querySelector('#nd-ch'),sv=r.querySelector('#nd-sv'),db=r.querySelector('#nd-db');
  add(ph,'hot');
  await send(r,'M848 188L848 378',{label:'loan',color:'#f5d63d',ms:1100});
  sfx('ding');
  ph.classList.remove('hot');add(ph,'ok');
  add(sv,'hot');
  await W(300);
  await send(r,'M848 378L1048 378',{label:'SQL',color:'#a8e6b8',ms:1100});
  sv.classList.remove('hot');add(sv,'ok');
  add(db,'ok');
  add(ch,'ok');
  sfx('success');
  await W(400);
 }},
/* S02 */
{card:['02','Kiến trúc hệ thống','red'],
 html:`<h2 class="h fade" id="h">Ai <span class="mk" id="mk">quyết định</span> cho mượn?</h2>
  ${wires([['M100 190H370','draw flow','w1'],['M370 420H100','draw flow','w2'],['M370 190H560L768 313','draw flow','w3'],['M100 420V313H768','draw flow','w4'],['M768 313H1108','draw flow','w5']])}
  <div class="tag fade" style="left:184px;top:154px;font-size:12px">APDU · USB</div>
  <div class="tag fade" style="left:212px;top:384px;font-size:12px">NFC</div>
  <div class="tag fade" style="left:470px;top:154px;font-size:12px">HTTPS</div>
  <div class="tag fade" style="left:470px;top:277px;font-size:12px">HTTPS</div>
  ${IT.node('chip','Thẻ Java Card',60,150,80,'card')}
  ${IT.node('pc','Máy bàn JavaFX',330,150,80,'desk')}
  ${IT.node('phone','App Android',60,380,80,'ph')}
  ${IT.node('code','Tag sách NFC',330,380,80,'tag')}
  ${IT.node('server','Server Spring Boot',720,265,96,'sv')}
  ${IT.node('db','PostgreSQL',1060,265,96,'db')}
  <div class="req" id="rq1" style="left:440px;top:520px"><span class="mth POST">POST</span>/api/loans {tagId}</div>
  <div class="req" id="rq2" style="left:840px;top:520px"><span class="code200">201 Created</span> Loan</div>
  <div class="note" id="nt" style="left:880px;top:110px;width:340px;--r:2deg">Thẻ không giữ khoản mượn. Điện thoại không tự quyết.</div>`,
 async run(r){
  add(r.querySelector('#h'));await W(350);
  add(r.querySelector('#mk'),'on');sfx('ding');await W(350);
  await seq(r.querySelectorAll('.itn'),160,'pop');await W(250);
  await seq(r.querySelectorAll('.wires path'),150,'tick');
  r.querySelectorAll('.tag').forEach(t=>add(t));await W(350);
  const tag=r.querySelector('#tag'),ph=r.querySelector('#ph'),sv=r.querySelector('#sv'),db=r.querySelector('#db');
  await moveTo(tag,.5,.5);await click();fx(tag,'pulse');await W(250);
  await send(r,'M370 420H100',{label:'tagId',ms:950,color:'#f5d63d'});sfx('tick');fx(ph,'pulse');await W(250);
  add(r.querySelector('#rq1'));sfx('pop');await W(400);
  await send(r,'M100 420V313H768',{label:'POST',ms:1350,color:'#c9d3ff'});
  add(sv,'hot');fx(sv,'pulse');sfx('ding');await W(400);
  await send(r,'M768 313H1108',{label:'SQL',ms:950,color:'#f5d63d'});
  add(db,'hot');fx(db,'pulse');sfx('tick');await W(400);
  await send(r,'M768 313H100V420',{label:'201',ms:1350,color:'#a8e6b8'});
  add(ph,'ok');fx(ph,'pulse');await W(300);
  add(r.querySelector('#rq2'));sfx('success');await W(450);
  add(r.querySelector('#nt'));sfx('impact');
 }},
/* S03 */
{card:['03','Hai loại chip','green'],
 html:`<h2 class="h fade" id="h">Hai chip, <span class="mk" id="mk">hai vai trò</span></h2>
  ${win('TAG SÁCH — ISO 15693',`<div class="wb" style="padding:12px 14px"><div style="display:flex;align-items:center;justify-content:center;height:68px;padding-bottom:8px;margin-bottom:8px;border-bottom:2px solid var(--ink)">${IT.svg('code',64)}</div><dl class="kv" style="display:flex;flex-direction:column;gap:4px;margin:0">${[['Chuẩn','ISO 15693 (NfcV)'],['Dữ liệu','mô hình ISO 28560'],['Chống trộm','bit AFI/EAS'],['APDU','không có','ap1'],['App đọc','chỉ UID của tag']].map(([k,v,id])=>`<div class="ln"${id?` id="${id}"`:''} style="display:grid;grid-template-columns:112px 1fr;gap:8px;padding:4px 6px;align-items:baseline;transition:background .25s"><dt style="margin:0;font:700 13px/1.35 var(--mono);color:var(--navy)">${k}</dt><dd style="margin:0;font:500 15px/1.35 var(--sans);color:var(--ink)">${v}</dd></div>`).join('')}</dl></div>`,'left:36px;top:100px;width:520px;height:340px','w1')}
  <div class="sticker" id="vs" style="left:595px;top:240px">VS</div>
  ${win('THẺ THÀNH VIÊN — Java Card',`<div class="wb" style="padding:12px 14px"><div style="display:flex;align-items:center;justify-content:center;gap:20px;height:68px;padding-bottom:8px;margin-bottom:8px;border-bottom:2px solid var(--ink)">${IT.svg('chip',64)}${IT.svg('lock',56)}</div><dl class="kv" style="display:flex;flex-direction:column;gap:4px;margin:0">${[['Nền tảng','Java Card 2.2.2'],['Giao tiếp','APDU, CLA 80','ap2'],['Dữ liệu','AES-128-CBC sau PIN'],['Xác thực','RSA-2048 ký challenge'],['PIN','6 số, sai 3 lần khoá thẻ']].map(([k,v,id])=>`<div class="ln"${id?` id="${id}"`:''} style="display:grid;grid-template-columns:104px 1fr;gap:8px;padding:4px 6px;align-items:baseline;transition:background .25s"><dt style="margin:0;font:700 13px/1.35 var(--mono);color:var(--navy)">${k}</dt><dd style="margin:0;font:500 15px/1.35 var(--sans);color:var(--ink)">${v}</dd></div>`).join('')}</dl></div>`,'left:700px;top:100px;width:540px;height:340px','w2')}
  <div class="note" id="nt" style="left:300px;top:475px;width:680px;--r:-1deg;font-size:16px;line-height:1.45">App thành viên không giữ mật khẩu tag và không ghi tag. Chỉ đọc UID rồi xin server.</div>`,
 async run(r){
  add(r.querySelector('#h'));await W(350);
  add(r.querySelector('#mk'),'on');sfx('ding');await W(400);
  add(r.querySelector('.w1'));sfx('pop');await W(400);
  await seq(r.querySelectorAll('.w1 .ln'),380,'tick');await W(350);
  const vs=r.querySelector('#vs');add(vs);sfx('pop');await W(450);
  add(r.querySelector('.w2'));sfx('pop');await W(400);
  await seq(r.querySelectorAll('.w2 .ln'),380,'tick');await W(450);
  const ap1=r.querySelector('#ap1');
  await moveTo(ap1,.5,.5);await click();
  ap1.style.background='var(--yellow)';ap1.style.outline='2px solid var(--ink)';sfx('ding');await W(500);
  const ap2=r.querySelector('#ap2');
  await moveTo(ap2,.5,.5);await click();
  ap2.style.background='var(--yellow)';ap2.style.outline='2px solid var(--ink)';sfx('ding');await W(450);
  fx(vs,'pulse');sfx('pop');await W(500);
  add(r.querySelector('#nt'));sfx('impact');await W(450);
 }},
/* S04 */
{card:['04','Mã PIN','blue'],
 html:`<h2 class="h fade" id="h">Sai PIN <span class="mk" id="mk">3 lần</span> là khoá</h2>
  ${win('Kiosk — VERIFY PIN',`<div class="wb" style="padding:20px;height:calc(100% - 24px);box-sizing:border-box;display:flex;flex-direction:column;justify-content:space-between">
    <div style="display:flex;align-items:center;gap:16px">
      <div class="avatar">ST</div>
      <div style="font:700 18px/1.3 var(--mono)">Thẻ 4F2A…9C10</div>
      <div id="lk" style="margin-left:auto">${IT.svg('lock',40)}</div>
    </div>
    <div>
      <div style="font:700 15px/1.2 var(--sans);margin-bottom:8px">Nhập PIN (6 số)</div>
      <div class="field" id="f" style="letter-spacing:3px"><span class="caret"></span></div>
    </div>
    <div style="display:flex;align-items:center;justify-content:space-between">
      <div id="tries" style="font:600 15px/1.3 var(--mono)">Còn 3 lần thử</div>
      <span class="bev" id="ok" style="padding:6px 28px;font:700 15px var(--mono)">OK</span>
    </div>
  </div>`,'left:60px;top:110px;width:520px;height:330px','w1')}
  ${win('APDU log',`<div class="term" id="lg" style="white-space:pre;font-size:15px;line-height:1.85">${[
    ['&gt; 80 20 00 00 06 [PIN]',''],
    ['&lt; 63 C2   sai PIN, còn 2 lần',' err'],
    ['&gt; 80 20 00 00 06 [PIN]',''],
    ['&lt; 63 C1   sai PIN, còn 1 lần',' err'],
    ['&gt; 80 20 00 00 06 [PIN]',''],
    ['&lt; 69 83   PIN đã bị khoá',' err']
  ].map(([t,c])=>`<div class="ln${c}">${t}</div>`).join('')}</div>`,'left:640px;top:110px;width:600px;height:330px','w2')}
  <div class="stamp" id="sp" style="left:200px;top:470px;font-size:20px;font-family:var(--sans);font-weight:800">THẺ BỊ KHOÁ · GẶP THỦ THƯ</div>
  <div class="note" id="nt" style="left:700px;top:470px;width:500px;--r:1deg;font:500 16px/1.45 var(--sans)">Chỉ khoá admin (C4) mở lại được, sau khi thủ thư kiểm tra giấy tờ.</div>`,
 async run(r){
  add(r.querySelector('#h'));await W(350);
  add(r.querySelector('#mk'),'on');sfx('ding');await W(350);
  const w1=r.querySelector('.w1'),w2=r.querySelector('.w2'),f=r.querySelector('#f'),ok=r.querySelector('#ok'),tr=r.querySelector('#tries'),lns=r.querySelectorAll('#lg .ln'),lk=r.querySelector('#lk');
  add(w1);sfx('pop');await W(300);
  add(w2);sfx('pop');await W(450);
  const msgs=['Còn 2 lần thử','Còn 1 lần thử','Đã khoá'];
  for(let i=0;i<3;i++){
    if(i>0){await moveTo(f,.25,.5);await W(150)}
    await type(f,'••••••',60);await W(250);
    await moveTo(ok,.5,.5);await click();
    add(lns[i*2]);sfx('tick');await W(350);
    add(lns[i*2+1]);fx(w1,'shake');sfx('error');
    tr.textContent=msgs[i];
    if(i===2){tr.style.color='var(--red)';fx(lk,'pulse')}
    await W(550);
    f.innerHTML='<span class="caret"></span>';
    await W(350);
  }
  await W(250);
  add(r.querySelector('#sp'));sfx('impact');await W(500);
  add(r.querySelector('#nt'));sfx('pop');
 }},
/* S05 */
{card:['05','Xác thực thẻ RSA','red'],
 html:`<h2 class="h fade" id="h">Thẻ thật hay <span class="mk" id="mk">thẻ giả?</span></h2>
  ${wires([['M124 184H604','draw flow','w1'],['M604 184H1084','draw flow','w2']])}
  ${IT.node('server','Server',80,140,88,'sv')}${IT.node('pc','Máy bàn',560,140,88,'pc')}${IT.node('chip','Thẻ Java Card',1040,140,88,'cd')}
  <div class="steps" style="left:36px;top:300px;width:1208px">${[['Xin nonce','server cấp 32 byte ngẫu nhiên, dùng 1 lần, 60 s'],['Thẻ ký','RSA-2048, SHA-256(cardId ‖ nonce)'],['Server kiểm','bằng khoá công khai đã lưu lúc cấp thẻ'],['Rồi mới hỏi PIN','người dùng không gõ PIN vào thẻ giả']].map(([t,d],i)=>`<div class="st"><b><span class="n">0${i+1}</span>${t}</b><small>${d}</small></div>`).join('<div class="pipe">→</div>')}</div>
  <div class="req" id="okr" style="left:160px;top:450px"><span class="code200">200 OK</span> TokenPair</div>
  <div class="req" id="bad" style="left:700px;top:450px"><span class="code500">401 CARD_AUTH_FAILED</span> chữ ký sai</div>
  <div class="lbl" id="aha" style="left:160px;top:535px;font:700 15px/1.3 var(--sans)">Khoá riêng RSA sinh trên thẻ, không bao giờ rời thẻ — thẻ giả không thể ký đúng nonce mới</div>`,
 async run(r){
   add(r.querySelector('#h'));await W(300);
   add(r.querySelector('#mk'),'on');sfx('ding');await W(300);
   await seq(r.querySelectorAll('.itn'),200,'pop');
   await seq(r.querySelectorAll('.wires path'),250,'tick');await W(250);
   const st=r.querySelectorAll('.st'),sv=r.querySelector('#sv'),cd=r.querySelector('#cd');
   await moveTo(st[0],.5,.5);await click();
   st[0].classList.add('on');
   await send(r,'M124 184H1084',{label:'nonce',ms:1000,color:'#f5d63d'});await W(250);
   st[0].classList.replace('on','done');st[1].classList.add('on');
   fx(cd,'pulse');sfx('tick');await W(300);
   await send(r,'M1084 184H124',{label:'sig',ms:1000,color:'#c9d3ff'});await W(250);
   st[1].classList.replace('on','done');st[2].classList.add('on');
   add(sv,'ok');add(r.querySelector('#okr'));sfx('success');await W(550);
   st[2].classList.replace('on','done');st[3].classList.add('on');sfx('ding');await W(750);
   sv.classList.remove('ok');st.forEach(s=>s.classList.remove('on','done'));
   await moveTo(cd,.5,.5);await click();
   const lb=[...cd.querySelectorAll('*')].find(e=>!e.children.length&&e.textContent.trim()==='Thẻ Java Card');
   if(lb)lb.textContent='Thẻ giả';
   else [...cd.childNodes].forEach(n=>{if(n.nodeType===3&&n.textContent.includes('Thẻ Java Card'))n.textContent='Thẻ giả'});
   add(cd,'bad');fx(cd,'shake');sfx('error');await W(350);
   st[0].classList.add('on');
   await send(r,'M124 184H1084',{label:'nonce',ms:950,color:'#f5d63d'});
   st[0].classList.replace('on','done');st[1].classList.add('on');await W(250);
   await send(r,'M1084 184H124',{label:'sig?',ms:950,color:'#f7c5c9'});
   st[1].classList.replace('on','done');st[2].classList.add('on');
   add(sv,'bad');fx(sv,'shake');sfx('error');
   add(r.querySelector('#bad'));await W(450);
   add(r.querySelector('#aha'));sfx('impact');
 }},
/* S06 */
{card:['06','Tự mượn sách','green'],
 html:`<h2 class="h fade" id="h">Chạm sách, <span class="mk" id="mk">server ghi sổ</span></h2>
  <div class="phone95" id="ph" style="left:60px;top:96px"><div class="scr"><div class="sb"><span>9:41</span><span>NFC</span></div><div class="ab">ShelfTap</div><div class="view" id="vw"><div class="card95">Chạm gáy sách vào lưng máy</div><div class="card95" id="res" style="opacity:0;transition:opacity .35s;background:var(--mint)">✓ Đã mượn · hạn 14 ngày</div></div></div></div>
  ${IT.node('code','Tag sách',340,420,64,'tg')}
  <div class="steps" style="left:380px;top:110px;width:860px"><div class="st"><b><span class="n">01</span>Đọc UID</b><small>chỉ ID của tag, không ghi tag</small></div><div class="pipe">→</div><div class="st"><b><span class="n">02</span>POST /api/loans</b><small>{ tagId }</small></div><div class="pipe">→</div><div class="st"><b><span class="n">03</span>Kiểm chính sách</b><small id="pol">${['còn sách?','tối đa 5?','nợ phạt?','đặt trước?'].map(t=>`<span class="fade">${t}</span>`).join(' ')}</small></div><div class="pipe">→</div><div class="st"><b><span class="n">04</span>201 Loan</b><small>ghi audit log kèm deviceId</small></div></div>
  <div class="req" id="r1" style="left:420px;top:290px;max-width:380px;white-space:normal;line-height:1.4"><span class="mth POST">POST</span>/api/loans {"tagId":"D4C3…04E0"}</div>
  <div class="req" id="r2" style="left:420px;top:350px;max-width:380px;white-space:normal;line-height:1.4"><span class="code200">201 Created</span> Loan · hạn 14 ngày</div>
  <div class="req" id="r3" style="left:420px;top:410px;max-width:380px;white-space:normal;line-height:1.4"><span class="code500">409 COPY_NOT_AVAILABLE</span> chạm lần 2, cùng cuốn</div>
  <div class="note" id="nt" style="left:820px;top:300px;width:400px;--r:2deg">Hai lần chạm cùng lúc không thể cùng mượn một cuốn: server khoá dòng trong một giao dịch.</div>
  <div class="tag fade" id="gl" style="left:820px;top:470px">MỤC TIÊU: CHẠM → KẾT QUẢ &lt; 1 s</div>`,
 async run(r){
  const ph=r.querySelector('#ph'),tg=r.querySelector('#tg'),res=r.querySelector('#res'),st=r.querySelectorAll('.st'),r1=r.querySelector('#r1'),r2=r.querySelector('#r2'),r3=r.querySelector('#r3'),nt=r.querySelector('#nt'),gl=r.querySelector('#gl');
  add(r.querySelector('#h'));await W(350);
  add(r.querySelector('#mk'),'on');sfx('ding');await W(350);
  add(ph);sfx('pop');await W(300);
  add(tg);sfx('pop');await W(450);
  await drag(tg,150,300);fx(ph,'pulse');sfx('ding');add(tg,'ok');await W(400);
  tg.style.transition='left .35s,top .35s';tg.style.left='340px';tg.style.top='420px';await W(400);tg.style.transition='';
  add(st[0],'on');sfx('tick');await W(600);
  st[0].classList.remove('on');add(st[0],'done');add(st[1],'on');sfx('tick');
  await send(r,'M300 310H420',{label:'tagId',color:'#c9d3ff',ms:550});
  add(r1);sfx('pop');await W(550);
  st[1].classList.remove('on');add(st[1],'done');add(st[2],'on');
  await seq(r.querySelectorAll('#pol .fade'),260,'tick');await W(400);
  st[2].classList.remove('on');add(st[2],'done');add(st[3],'on');await W(300);
  add(r2);sfx('pop');await W(350);
  res.style.opacity='1';fx(res,'pulse');sfx('success');
  st[3].classList.remove('on');add(st[3],'done');await W(900);
  tg.classList.remove('ok');
  await drag(tg,150,300);fx(ph,'shake');add(tg,'bad');
  await send(r,'M300 430H420',{label:'tagId',color:'#f7c5c9',ms:450});
  add(r3);sfx('error');await W(450);
  tg.style.transition='left .35s,top .35s';tg.style.left='340px';tg.style.top='420px';await W(450);tg.style.transition='';
  add(nt);sfx('pop');await W(600);
  add(gl);fx(gl,'pulse');sfx('ding');
 }},
/* S07 */
{card:['07','Cổng an ninh','blue'],
 html:`<h2 class="h fade" id="h">Cổng chỉ hỏi <span class="mk" id="mk" style="--c:#f7c5c9">có hay không</span></h2>
  ${wires([['M150 300H565','flow'],['M680 300H1080','flow','wr2']])}
  ${IT.node('code','Sách ra cửa',70,260,80,'bk')}${IT.node('firewall','Cổng (mô phỏng)',575,250,96,'gt')}${IT.node('server','Server',1090,260,80,'sv')}
  ${win('gate.log',`<div class="term">${['GET /api/gate/D4C3B2A1080104E0','X-Gate-Key: ******** <span class="w">(so sánh constant-time)</span>','<span class="g">→ { onLoan: true }  cho qua</span>','<span class="err">→ { onLoan: false } báo động</span>','<span class="w">không trả tên, không trả lịch sử đọc</span>'].map(t=>`<div class="ln">${t}</div>`).join('')}</div>`,'left:150px;top:410px;width:620px;height:180px','w1')}
  <div class="note" id="nt" style="left:830px;top:430px;width:400px;--r:2deg">Lịch sử đọc là dữ liệu cá nhân nhạy cảm (Nghị định 13/2023), nên cổng không cần biết ai mượn.</div>`,
 async run(r){
  add(r.querySelector('#h'));await W(350);
  add(r.querySelector('#mk'),'on');sfx('ding');await W(350);
  await seq(r.querySelectorAll('.itn'),220,'pop');await W(300);
  add(r.querySelector('.w1'));sfx('pop');await W(250);
  await lines(r.querySelector('.w1'),'.ln',250);await W(350);
  const gt=r.querySelector('#gt'),sv=r.querySelector('#sv'),wr2=r.querySelector('#wr2');
  await moveTo(gt,.5,.3);await click();await W(300);
  await send(r,'M110 300H1130',{label:'GET',ms:1400,color:'#a8e6b8'});
  sfx('ding');add(gt,'ok');add(sv,'ok');add(wr2,'ok');fx(sv,'pulse');await W(500);
  gt.classList.remove('ok');sv.classList.remove('ok');wr2.classList.remove('ok');
  await send(r,'M110 300H623',{label:'GET',ms:950,color:'#f7c5c9'});
  fx(gt,'shake');add(gt,'bad');sfx('error');await W(600);
  gt.classList.remove('bad');
  await send(r,'M110 300H1130',{label:'GET',ms:1400,color:'#a8e6b8'});
  sfx('ding');add(gt,'ok');add(sv,'ok');add(wr2,'ok');fx(sv,'pulse');await W(500);
  add(r.querySelector('#nt'));sfx('impact');await W(400);
 }},
/* S08 */
{card:['08','Tổng kết','red'],
 html:`<h2 class="h fade" id="h">Năm điều <span class="mk" id="mk">cần nhớ</span></h2>
  ${[
    ['server.exe','Server là nơi duy nhất quyết định cho mượn.'],
    ['tag.exe','App chỉ đọc UID tag, không giữ mật khẩu tag.'],
    ['pin.exe','PIN 6 số, sai 3 lần khoá thẻ.'],
    ['rsa.exe','Xác thực thẻ bằng RSA trước khi hỏi PIN.'],
    ['privacy.exe','Lịch sử đọc là dữ liệu nhạy cảm, thành viên được tắt.']
  ].map(([t,txt],i)=>win(t,`<div class="wb" style="padding:10px 16px"><div class="chk" style="font:600 17px/1.3 var(--sans)"><i></i>${txt}</div></div>`,`left:${60+i*60}px;top:${100+i*88}px;width:620px;height:92px`,'rc')).join('')}
  ${IT.node('shield','',1010,150,120,'sh')}${IT.node('lock','',1060,330,80,'lk')}
  <div class="stamp ok" id="sp" style="left:955px;top:520px;font:800 18px/1.2 var(--sans)">✓ TỪ THẺ TỚI SERVER</div>`,
 async run(r){
   add(r.querySelector('#h'));await W(450);
   add(r.querySelector('#mk'),'on');sfx('ding');await W(500);
   const ws=r.querySelectorAll('.rc'),cs=r.querySelectorAll('.rc .chk');
   for(let i=0;i<ws.length;i++){
     add(ws[i]);sfx('pop');await W(350);
     if(i===0||i===ws.length-1){await moveTo(cs[i].querySelector('i'),.5,.5);await click();}else{await W(300);}
     add(cs[i],'on');sfx('ding');await W(550);
   }
   await seq(r.querySelectorAll('.itn'),350,'pop');await W(350);
   fx(r.querySelector('#sh'),'pulse');await W(500);
   add(r.querySelector('#sp'));sfx('success');await W(500);
 }}
]
