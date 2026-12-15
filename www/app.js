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
  busy: false, // 촬영/녹화 전환 중 중복 탭 방지
  media: 'photo', // photo | video, 모든 모드에서 교체 가능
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
    const zoomVal = z.querySelector('#zoomVal');
    z.querySelector('#zoomRange').oninput = (e) => {
      state.zoom = parseFloat(e.target.value);
      if (zoomVal) zoomVal.textContent = state.zoom + 'x';
    };
    const b = row(`<label>밝기</label><input type="range" id="brightRange" min="-50" max="50" step="5" value="${state.brightness}"><span class="val" id="brightVal">${state.brightness > 0 ? '+' : ''}${state.brightness}</span>`);
    const brightVal = b.querySelector('#brightVal');
    b.querySelector('#brightRange').oninput = (e) => {
      state.brightness = parseInt(e.target.value, 10);
      if (brightVal) brightVal.textContent = (state.brightness > 0 ? '+' : '') + state.brightness;
      applyTint();
    };
  } else if (state.mode === 'vlog') {
    row(`<label>영상</label><span style="font-size:13px">아래 빨간 버튼을 누르면 녹화 시작, 다시 누르면 저장돼.</span>`);
  } else if (state.mode === 'product') {
    row(`<label>가이드</label><span style="font-size:13px">노란 정사각형 안에 제품을 맞춰봐. 찍으면 정사각형으로 잘려서 저장돼.</span>`);
  }
  const video = state.media === 'video';
  $('shoot').textContent = video ? (state.recording ? '정지' : '녹화') : '촬영';
  $('shoot').classList.toggle('rec', video);
  $('mediaPhoto').classList.toggle('on', !video);
  $('mediaVideo').classList.toggle('on', video);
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

// 미리보기 시작/전환/복귀가 겹치면 stop/start가 엇갈려 죽을 수 있어 한 줄로 세운다.
let previewChain = Promise.resolve();
function withTimeout(promise, ms) {
  return Promise.race([
    promise,
    new Promise((_, reject) => setTimeout(() => reject(new Error('timeout')), ms)),
  ]);
}
function startPreview(position) {
  const run = async () => {
    if (!CameraPreview) { msg('카메라 플러그인을 못 찾았어. 앱으로 실행해줘.'); return; }
    state.started = false;
    try { await withTimeout(CameraPreview.stop(), 2000); } catch (e) { /* 처음엔 안 떠 있거나 응답 없음 */ }
    await new Promise((res) => setTimeout(res, 150));
    await withTimeout(CameraPreview.start({
      position,
      toBack: true,
      enableZoom: true, // 핀치 줌
      storeToFile: false, // 플러그인이 파일로 저장하지 않게 (저장은 우리 코드만)
      width: window.screen.width,
      height: window.screen.height,
    }), 4000);
    state.position = position;
    state.started = true;
    // 재시작하면 플래시 설정이 풀릴 수 있어 다시 적용한다.
    if (state.flash !== 'off') {
      try { await CameraPreview.setFlashMode({ flashMode: state.flash }); } catch (e) { /* 지원 안 하면 무시 */ }
    }
  };
  previewChain = previewChain.then(run, run);
  return previewChain;
}

async function setMode(mode) {
  if (!MODES[mode]) return;
  if (state.recording) { msg('녹화 중에는 모드를 바꿀 수 없어.'); return; }
  if (state.busy) { msg('촬영 중에는 모드를 바꿀 수 없어.'); return; }
  state.mode = mode;
  state.media = mode === 'vlog' ? 'video' : 'photo';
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

// 찍은 사진을 화면 방향에 맞게 세운 캔버스를 돌려준다.
// EXIF는 믿지 않는다: 플러그인 기본값(disableExifHeaderStripping=true)은 회전을
// 안 풀어주고, 전면 카메라 회전값 계산에도 버그가 있어 EXIF가 틀리거나 없을 수 있다.
// 대신 촬영 시점 화면 방향과 사진 가로세로 비율로 강제 보정한다.
async function uprightCanvas(base64) {
  const blob = await (await fetch('data:image/jpeg;base64,' + base64)).blob();
  let bmp;
  // EXIF가 제대로 붙은 경우 브라우저가 알아서 세워주게 한다.
  try { bmp = await createImageBitmap(blob, { imageOrientation: 'from-image' }); }
  catch (e) { bmp = await createImageBitmap(blob); }
  const portraitScreen = window.innerHeight >= window.innerWidth;
  const landscapePhoto = bmp.width > bmp.height;
  // 세로로 들고 찍었는데 사진이 가로로 누워 있으면 90도 돌려 세운다.
  // 실기기(S25 Ultra) 확인: 전면은 시계방향으로 돌리면 180도 뒤집혀 저장돼서
  // 반시계방향이 맞다. 후면은 아직 확인 전이라 기존 시계방향을 그대로 둔다.
  const rotate = portraitScreen && landscapePhoto;
  const canvas = document.createElement('canvas');
  canvas.width = rotate ? bmp.height : bmp.width;
  canvas.height = rotate ? bmp.width : bmp.height;
  const ctx = canvas.getContext('2d');
  if (rotate && state.position === 'front') {
    ctx.translate(0, canvas.height);
    ctx.rotate(-Math.PI / 2); // 반시계방향 90도 (전면)
  } else if (rotate) {
    ctx.translate(canvas.width, 0);
    ctx.rotate(Math.PI / 2); // 시계방향 90도 (후면)
  }
  ctx.drawImage(bmp, 0, 0);
  if (bmp.close) bmp.close();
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
  const thumb = $('thumb');
  thumb.src = dataUrl;
  thumb.style.visibility = 'visible';
  if (Filesystem) {
    const name = `buga_${Date.now()}.jpg`;
    try {
      await Filesystem.writeFile({
        path: 'BugaCamera/' + name,
        data: dataUrl.split(',')[1],
        directory: 'DOCUMENTS',
        recursive: true,
      });
      msg('저장했어 📸 (문서/BugaCamera)');
    } catch (e) {
      msg('찍긴 했는데 저장에 실패했어. 저장 공간을 확인해줘.');
    }
  } else {
    msg('찍었어 📸');
  }
}

async function capture() {
  if (!CameraPreview) return;
  const shot = await CameraPreview.capture({ quality: 92 });
  if (!shot || !shot.value) throw new Error('사진 데이터를 못 받음');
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
  if (typeof p === 'string' && p) {
    // 캐시 하위 경로면 하위 폴더까지 유지해야 copy가 찾는다.
    const marker = '/cache/';
    const idx = p.lastIndexOf(marker);
    name = idx >= 0 ? p.slice(idx + marker.length) : p.split('/').pop();
  }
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
    try {
      await CameraPreview.startRecordVideo({ position: state.position, withFlash: state.flash === 'torch' });
    } catch (e) {
      msg('녹화를 시작 못 했어. 카메라/마이크 권한을 확인해줘.');
      renderControls();
      return;
    }
    state.recording = true;
    state.recStartedAt = Date.now();
    $('recTime').textContent = '● 00:00';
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
  // 중복 탭으로 사진이 두 장 저장되는 것을 막는다.
  if (state.busy) return;
  state.busy = true;
  try {
    if (state.media === 'video') { await toggleRecord(); return; }
    if (state.mode === 'selfie' && state.timerOn) await countdown(3);
    await capture();
  } catch (e) {
    msg('촬영에 실패했어. 카메라 권한을 확인해줘.');
  } finally {
    state.busy = false;
  }
};

$('flip').onclick = async () => {
  if (state.recording) { msg('녹화 중에는 전환할 수 없어.'); return; }
  if (state.busy) { msg('촬영 중에는 전환할 수 없어.'); return; }
  try {
    await startPreview(state.position === 'front' ? 'rear' : 'front');
  } catch (e) { msg('카메라 전환에 실패했어.'); }
};

$('flashBtn').onclick = async () => {
  const order = ['off', 'auto', 'on', 'torch'];
  const labels = { off: '⚡ 끔', auto: '⚡ 자동', on: '⚡ 켬', torch: '🔦 손전등' };
  const prev = state.flash;
  const next = order[(order.indexOf(prev) + 1) % order.length];
  const apply = (v) => {
    state.flash = v;
    $('flashBtn').textContent = labels[v];
    $('flashBtn').classList.toggle('on', v !== 'off');
  };
  apply(next);
  if (CameraPreview && state.started) {
    try { await CameraPreview.setFlashMode({ flashMode: next }); }
    catch (e) {
      apply(prev); // 실패하면 표시와 실제 상태가 어긋나지 않게 되돌린다.
      msg('이 카메라는 그 플래시 모드를 지원 안 해.');
    }
  }
};

let settingsOpen = false;
$('settingsBtn').onclick = () => {
  settingsOpen = !settingsOpen;
  $('controls').style.display = settingsOpen ? 'block' : 'none';
  $('settingsBtn').classList.toggle('on', settingsOpen);
};

document.querySelectorAll('#tabs button').forEach((b) => {
  b.onclick = () => setMode(b.dataset.mode);
});


// 다른 앱 갔다 돌아오면 미리보기가 죽어 있어서 다시 켠다.
let restartTimer = null;
function scheduleRestart() {
  if (state.recording || state.busy) return;
  clearTimeout(restartTimer);
  restartTimer = setTimeout(restartPreview, 400);
}
async function restartPreview() {
  if (state.recording || state.busy) return;
  const delays = [0, 600, 1200, 2000, 3000];
  for (const d of delays) {
    if (d) await new Promise((res) => setTimeout(res, d));
    try { await startPreview(state.position); return; }
    catch (e) { /* 다음 간격에 다시 시도 */ }
  }
  msg('카메라를 다시 못 켰어. 모드를 바꿔보거나 앱을 다시 열어줘.');
}
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState === 'visible') scheduleRestart();
});
if (Plugins.App) {
  Plugins.App.addListener('appStateChange', ({ isActive }) => {
    if (isActive) scheduleRestart();
  });
  Plugins.App.addListener('resume', scheduleRestart);
}
window.addEventListener('focus', scheduleRestart);

$('mediaPhoto').onclick = () => { if (!state.recording) { state.media = 'photo'; renderControls(); } };
$('mediaVideo').onclick = () => { if (!state.recording) { state.media = 'video'; renderControls(); } };

buildGrid();
setMode('selfie');
