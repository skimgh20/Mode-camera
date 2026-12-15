'use strict';

// 까망카메라: Capacitor + @capacitor-community/camera-preview
// 미리보기는 웹뷰 뒤(toBack)에 뜨고, 필터/줌/밝기는 찍은 사진을 캔버스로 보정해 저장한다.
const Plugins = (window.Capacitor && window.Capacitor.Plugins) || {};
const CameraPreview = Plugins.CameraPreview;
const Filesystem = Plugins.Filesystem;

const MODES = {
  selfie: {
    desc: '🤳 셀피 · 전면 카메라, 피부 보정 필터',
    position: 'front',
    filter: 'brightness(1.12) saturate(1.05) contrast(0.96)',
    tint: 'rgba(255,230,220,0.10)',
  },
  concert: {
    desc: '🎤 콘서트 · 줌은 화면을 두 손가락으로 벌려도 돼. 폰을 두 손으로 잡고 팔꿈치를 몸에 붙이면 덜 흔들려.',
    position: 'rear',
    filter: '',
    tint: 'transparent',
  },
  vlog: {
    desc: '👶 육아 브이로그 · 영상 촬영 모드, 밝은 색감',
    position: 'rear',
    filter: 'brightness(1.08) saturate(1.18)',
    tint: 'rgba(255,240,200,0.07)',
  },
  product: {
    desc: '🛍️ 제품 촬영 · 격자선과 정사각형 가이드, 선명한 색감',
    position: 'rear',
    filter: 'saturate(1.25) contrast(1.12) brightness(1.03)',
    tint: 'transparent',
  },
};

const state = {
  mode: 'selfie',
  position: 'front',
  flash: 'off',
  timerOn: false,
  mirror: true,
  zoom: 1,
  brightness: 0, // -50 ~ 50
  recording: false,
  recStartedAt: 0,
  recTimer: null,
  started: false,
};

const $ = (id) => document.getElementById(id);
const msg = (t) => { $('msg').textContent = t || ''; };

function buildGrid() {
  const g = $('grid');
  g.innerHTML = '';
  [33.333, 66.666].forEach((p) => {
    const v = document.createElement('div');
    v.style.cssText = `left:${p}%;top:0;width:1px;height:100%`;
    const h = document.createElement('div');
    h.style.cssText = `top:${p}%;left:0;height:1px;width:100%`;
    g.appendChild(v); g.appendChild(h);
  });
}

function renderControls() {
  const c = $('controls');
  c.innerHTML = '';
  const row = (html) => {
    const d = document.createElement('div');
    d.className = 'row';
    d.innerHTML = html;
    c.appendChild(d);
    return d;
  };
  if (state.mode === 'selfie') {
    const r = row(`<label>타이머</label><button id="timerBtn" class="${state.timerOn ? 'on' : ''}">⏱ 3초 ${state.timerOn ? '켜짐' : '꺼짐'}</button>
                   <button id="mirrorBtn" class="${state.mirror ? 'on' : ''}">🪞 좌우반전 ${state.mirror ? '켜짐' : '꺼짐'}</button>`);
    r.querySelector('#timerBtn').onclick = () => { state.timerOn = !state.timerOn; renderControls(); };
    r.querySelector('#mirrorBtn').onclick = () => { state.mirror = !state.mirror; renderControls(); };
  } else if (state.mode === 'concert') {
    const z = row(`<label>줌</label><input type="range" id="zoomRange" min="1" max="10" step="0.5" value="${state.zoom}"><span class="val" id="zoomVal">${state.zoom}x</span>`);
    z.querySelector('#zoomRange').oninput = (e) => {
      state.zoom = parseFloat(e.target.value);
      $('zoomVal').textContent = state.zoom + 'x';
    };
    const b = row(`<label>밝기</label><input type="range" id="brightRange" min="-50" max="50" step="5" value="${state.brightness}"><span class="val" id="brightVal">${state.brightness > 0 ? '+' : ''}${state.brightness}</span>`);
    b.querySelector('#brightRange').oninput = (e) => {
      state.brightness = parseInt(e.target.value, 10);
      $('brightVal').textContent = (state.brightness > 0 ? '+' : '') + state.brightness;
      applyTint();
    };
  } else if (state.mode === 'vlog') {
    row(`<label>영상</label><span style="font-size:16px">아래 빨간 버튼을 누르면 녹화 시작, 다시 누르면 저장돼.</span>`);
  } else if (state.mode === 'product') {
    row(`<label>가이드</label><span style="font-size:16px">노란 정사각형 안에 제품을 맞춰봐. 찍으면 정사각형으로 잘려서 저장돼.</span>`);
  }
  $('shoot').textContent = state.mode === 'vlog' ? (state.recording ? '정지' : '녹화') : '촬영';
  $('shoot').classList.toggle('rec', state.mode === 'vlog');
}

function applyTint() {
  let tint = MODES[state.mode].tint;
  if (state.mode === 'concert' && state.brightness !== 0) {
    tint = state.brightness > 0
      ? `rgba(255,255,255,${(state.brightness / 50) * 0.18})`
      : `rgba(0,0,0,${(-state.brightness / 50) * 0.25})`;
  }
  $('tint').style.background = tint;
}

async function startPreview(position) {
  if (!CameraPreview) { msg('카메라 플러그인을 못 찾았어. 앱으로 실행해줘.'); return; }
  try { await CameraPreview.stop(); } catch (e) { /* 처음엔 안 떠 있음 */ }
  await CameraPreview.start({
    position,
    toBack: true,
    enableZoom: true, // 핀치 줌
    storeToFile: false,
    width: window.screen.width,
    height: window.screen.height,
  });
  state.position = position;
  state.started = true;
}

async function setMode(mode) {
  if (state.recording) { msg('녹화 중에는 모드를 바꿀 수 없어.'); return; }
  state.mode = mode;
  document.querySelectorAll('#tabs button').forEach((b) =>
    b.classList.toggle('on', b.dataset.mode === mode));
  $('modeDesc').textContent = MODES[mode].desc;
  $('grid').style.display = mode === 'product' ? 'block' : 'none';
  $('squareGuide').style.display = mode === 'product' ? 'block' : 'none';
  if (mode !== 'concert') { state.zoom = 1; state.brightness = 0; }
  applyTint();
  renderControls();
  if (state.position !== MODES[mode].position || !state.started) {
    try { await startPreview(MODES[mode].position); }
    catch (e) { msg('카메라를 못 켰어. 권한을 허용했는지 확인해줘.'); }
  }
}

function currentFilter() {
  let f = MODES[state.mode].filter;
  if (state.mode === 'concert' && state.brightness !== 0) {
    f = `brightness(${1 + state.brightness / 100})`;
  }
  return f;
}

// JPEG EXIF 방향(1~8) 읽기. 플러그인이 회전을 안 풀어준 채 주므로 직접 세워야 한다.
function exifOrientation(base64) {
  try {
    const bin = atob(base64.slice(0, 65536));
    const v = new DataView(Uint8Array.from(bin, (c) => c.charCodeAt(0)).buffer);
    if (v.getUint16(0) !== 0xffd8) return 1;
    let off = 2;
    while (off + 4 <= v.byteLength) {
      const marker = v.getUint16(off);
      const len = v.getUint16(off + 2);
      if (marker === 0xffe1 && v.getUint32(off + 4) === 0x45786966) { // Exif
        const tiff = off + 10;
        const little = v.getUint16(tiff) === 0x4949;
        const ifd = tiff + v.getUint32(tiff + 4, little);
        const count = v.getUint16(ifd, little);
        for (let i = 0; i < count; i++) {
          const e = ifd + 2 + i * 12;
          if (v.getUint16(e, little) === 0x0112) return v.getUint16(e + 8, little) || 1;
        }
        return 1;
      }
      off += 2 + len;
    }
  } catch (e) { /* 못 읽으면 정상 방향으로 취급 */ }
  return 1;
}

// EXIF 방향대로 세운 캔버스를 돌려준다 (전면/후면 공통).
async function uprightCanvas(base64) {
  const orient = exifOrientation(base64);
  const blob = await (await fetch('data:image/jpeg;base64,' + base64)).blob();
  let bmp;
  try { bmp = await createImageBitmap(blob, { imageOrientation: 'none' }); }
  catch (e) { bmp = await createImageBitmap(blob); }
  const swap = orient >= 5 && orient <= 8;
  const canvas = document.createElement('canvas');
  canvas.width = swap ? bmp.height : bmp.width;
  canvas.height = swap ? bmp.width : bmp.height;
  const ctx = canvas.getContext('2d');
  const w = canvas.width, h = canvas.height;
  switch (orient) {
    case 2: ctx.setTransform(-1, 0, 0, 1, w, 0); break;
    case 3: ctx.setTransform(-1, 0, 0, -1, w, h); break;
    case 4: ctx.setTransform(1, 0, 0, -1, 0, h); break;
    case 5: ctx.setTransform(0, 1, 1, 0, 0, 0); break;
    case 6: ctx.setTransform(0, 1, -1, 0, w, 0); break;
    case 7: ctx.setTransform(0, -1, -1, 0, w, h); break;
    case 8: ctx.setTransform(0, -1, 1, 0, 0, h); break;
    default: break;
  }
  ctx.drawImage(bmp, 0, 0);
  return canvas;
}

// 찍은 사진(base64)을 모드 필터/줌/반전/정사각형으로 보정해 갤러리(Documents/BugaCamera)에 저장
async function processAndSave(base64) {
  const img = await uprightCanvas(base64);
  let sx = 0, sy = 0, sw = img.width, sh = img.height;
  if (state.mode === 'product') { // 가운데 정사각형
    const s = Math.min(img.width, img.height);
    sx = (img.width - s) / 2; sy = (img.height - s) / 2; sw = s; sh = s;
  } else if (state.mode === 'concert' && state.zoom > 1) { // 디지털 줌: 가운데 잘라내기
    sw = img.width / state.zoom; sh = img.height / state.zoom;
    sx = (img.width - sw) / 2; sy = (img.height - sh) / 2;
  }
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(sw); canvas.height = Math.round(sh);
  const ctx = canvas.getContext('2d');
  const f = currentFilter();
  if (f) ctx.filter = f;
  if (state.mode === 'selfie' && state.mirror && state.position === 'front') {
    ctx.translate(canvas.width, 0); ctx.scale(-1, 1);
  }
  ctx.drawImage(img, sx, sy, sw, sh, 0, 0, canvas.width, canvas.height);
  const dataUrl = canvas.toDataURL('image/jpeg', 0.92);
  $('thumb').src = dataUrl;
  if (Filesystem) {
    const name = `buga_${Date.now()}.jpg`;
    await Filesystem.writeFile({
      path: 'BugaCamera/' + name,
      data: dataUrl.split(',')[1],
      directory: 'DOCUMENTS',
      recursive: true,
    });
    msg('저장했어 📸 (문서/BugaCamera)');
  } else {
    msg('찍었어 📸');
  }
}

async function capture() {
  if (!CameraPreview) return;
  const shot = await CameraPreview.capture({ quality: 92 });
  await processAndSave(shot.value);
}

function countdown(sec) {
  return new Promise((res) => {
    const el = $('countdown');
    el.style.display = 'flex';
    let n = sec;
    el.textContent = n;
    const t = setInterval(() => {
      n -= 1;
      if (n <= 0) { clearInterval(t); el.style.display = 'none'; res(); }
      else el.textContent = n;
    }, 1000);
  });
}

// 녹화가 끝나면 앱 캐시(videoTmp*.mp4)에 남은 영상을 문서/BugaCamera로 옮겨 갤러리에서 찾을 수 있게 한다.
async function saveVideoToDocuments(result) {
  if (!Filesystem) throw new Error('Filesystem 플러그인 없음');
  let name = '';
  const p = result && (result.videoFilePath || result.value || result.path);
  if (typeof p === 'string' && p) name = p.split('/').pop();
  if (!name) {
    // 경로를 못 받았으면 캐시에서 가장 최근 videoTmp*.mp4를 찾는다.
    const list = await Filesystem.readdir({ path: '', directory: 'CACHE' });
    const files = (list.files || [])
      .map((f) => (typeof f === 'string' ? { name: f } : f))
      .filter((f) => /^videoTmp(_\d+)?\.mp4$/i.test(f.name))
      .sort((a, b) => (b.mtime || 0) - (a.mtime || 0));
    if (!files.length) throw new Error('캐시에서 영상 파일을 못 찾음');
    name = files[0].name;
  }
  try {
    await Filesystem.mkdir({ path: 'BugaCamera', directory: 'DOCUMENTS', recursive: true });
  } catch (e) { /* 이미 있으면 무시 */ }
  const dest = `BugaCamera/buga_video_${Date.now()}.mp4`;
  // 녹화 파일 마무리가 늦을 수 있어 잠깐 기다리며 재시도한다.
  let lastErr;
  for (let i = 0; i < 5; i++) {
    try {
      await Filesystem.copy({ from: name, directory: 'CACHE', to: dest, toDirectory: 'DOCUMENTS' });
      lastErr = null;
      break;
    } catch (e) {
      lastErr = e;
      await new Promise((res) => setTimeout(res, 400));
    }
  }
  if (lastErr) throw lastErr;
  try { await Filesystem.deleteFile({ path: name, directory: 'CACHE' }); } catch (e) { /* 복사됐으면 캐시 삭제 실패는 무시 */ }
  return dest;
}

async function toggleRecord() {
  if (!CameraPreview) return;
  if (!state.recording) {
    await CameraPreview.startRecordVideo({ position: state.position, withFlash: state.flash === 'torch' });
    state.recording = true;
    state.recStartedAt = Date.now();
    $('recTime').style.display = 'block';
    state.recTimer = setInterval(() => {
      const s = Math.floor((Date.now() - state.recStartedAt) / 1000);
      $('recTime').textContent = `● ${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
    }, 500);
    msg('녹화 중…');
  } else {
    clearInterval(state.recTimer);
    $('recTime').style.display = 'none';
    state.recording = false;
    try {
      const r = await CameraPreview.stopRecordVideo();
      try {
        await saveVideoToDocuments(r);
        msg('영상 저장했어 🎬 (문서/BugaCamera)');
      } catch (e) {
        msg('녹화는 끝났는데 갤러리 폴더로 복사에 실패했어. 영상은 앱 캐시에만 남아 있어 갤러리에서 안 보일 수 있어.');
      }
    } catch (e) {
      msg('녹화를 멈추는 데 실패했어. 영상이 저장됐는지 확인이 안 돼.');
    }
  }
  renderControls();
}

$('shoot').onclick = async () => {
  try {
    if (state.mode === 'vlog') { await toggleRecord(); return; }
    if (state.mode === 'selfie' && state.timerOn) await countdown(3);
    await capture();
  } catch (e) {
    msg('촬영에 실패했어. 카메라 권한을 확인해줘.');
  }
};

$('flip').onclick = async () => {
  if (state.recording) { msg('녹화 중에는 전환할 수 없어.'); return; }
  try {
    await startPreview(state.position === 'front' ? 'rear' : 'front');
  } catch (e) { msg('카메라 전환에 실패했어.'); }
};

$('flashBtn').onclick = async () => {
  const order = ['off', 'auto', 'on', 'torch'];
  const labels = { off: '⚡ 끔', auto: '⚡ 자동', on: '⚡ 켬', torch: '🔦 손전등' };
  state.flash = order[(order.indexOf(state.flash) + 1) % order.length];
  $('flashBtn').textContent = labels[state.flash];
  $('flashBtn').classList.toggle('on', state.flash !== 'off');
  if (CameraPreview) {
    try { await CameraPreview.setFlashMode({ flashMode: state.flash }); }
    catch (e) { msg('이 카메라는 그 플래시 모드를 지원 안 해.'); }
  }
};

document.querySelectorAll('#tabs button').forEach((b) => {
  b.onclick = () => setMode(b.dataset.mode);
});

buildGrid();
setMode('selfie');
