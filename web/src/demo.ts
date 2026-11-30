// Live demo: the same camera answers as the Android app, from a sample photo, an uploaded photo or
// this device's camera. Photos go to /api/look (Gemini on Vertex AI through the Glimpse server) and
// are not stored. No key or secret exists in this page.

type Box = { label: string; box: [number, number, number, number] };
type LookResult = { answer: string; kind: string; boxes: Box[]; ms: number };

const MAX_SIDE = 1024;
const LIVE_SECONDS = 30;
const LIVE_EVERY_MS = 3000;

export function initDemo(): void {
  const root = document.querySelector<HTMLElement>('[data-demo]');
  if (!root) return;

  const canvas = root.querySelector<HTMLCanvasElement>('[data-demo-canvas]')!;
  const video = root.querySelector<HTMLVideoElement>('[data-demo-video]')!;
  const form = root.querySelector<HTMLFormElement>('[data-demo-form]')!;
  const question = root.querySelector<HTMLInputElement>('[data-demo-question]')!;
  const answer = root.querySelector<HTMLElement>('[data-demo-answer]')!;
  const meta = root.querySelector<HTMLElement>('[data-demo-meta]')!;
  const fileInput = root.querySelector<HTMLInputElement>('[data-demo-file]')!;
  const cameraButton = root.querySelector<HTMLButtonElement>('[data-demo-camera]')!;
  const liveButton = root.querySelector<HTMLButtonElement>('[data-demo-live]')!;
  const speak = root.querySelector<HTMLInputElement>('[data-demo-speak]')!;
  const askButton = root.querySelector<HTMLButtonElement>('[data-demo-ask]')!;
  const ctx = canvas.getContext('2d')!;

  let photo: HTMLImageElement | HTMLCanvasElement | null = null;
  let photoName = '';
  let stream: MediaStream | null = null;
  let liveTimer: number | undefined;
  let liveEnds = 0;
  let lastLive = '';
  let busy = false;

  const say = (text: string) => {
    if (!speak.checked || !('speechSynthesis' in window)) return;
    window.speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(text);
    u.lang = 'en-IN';
    window.speechSynthesis.speak(u);
  };

  const setAnswer = (text: string, detail = '') => {
    answer.textContent = text;
    meta.textContent = detail;
  };

  // With the camera on, the canvas is a transparent layer over the video that holds only the boxes.
  const draw = (source: CanvasImageSource | null, w: number, h: number, boxes: Box[] = []) => {
    canvas.width = w;
    canvas.height = h;
    if (source) ctx.drawImage(source, 0, 0, w, h);
    else ctx.clearRect(0, 0, w, h);
    const line = Math.max(2, Math.round(w / 260));
    ctx.lineWidth = line;
    ctx.font = `700 ${Math.max(14, Math.round(w / 34))}px system-ui, sans-serif`;
    for (const { label, box } of boxes) {
      const [l, t, r, b] = [box[0] * w, box[1] * h, box[2] * w, box[3] * h];
      ctx.strokeStyle = '#5ef0a0';
      ctx.strokeRect(l, t, r - l, b - t);
      const tw = ctx.measureText(label).width + 12;
      const th = parseInt(ctx.font.split(' ')[1] ?? '16', 10) + 8;
      const ty = t > th ? t - th : t;
      ctx.fillStyle = 'rgba(4, 32, 20, 0.85)';
      ctx.fillRect(l, ty, tw, th);
      ctx.fillStyle = '#ffffff';
      ctx.fillText(label, l + 6, ty + th - 8);
    }
    canvas.setAttribute('aria-label', boxes.length
      ? `${photoName}. Glimpse marked: ${boxes.map((b) => b.label).join(', ')}.`
      : photoName || 'No photo yet');
  };

  const fit = (w: number, h: number) => {
    const scale = Math.min(1, MAX_SIDE / Math.max(w, h));
    return [Math.round(w * scale), Math.round(h * scale)] as const;
  };

  const showImage = (img: HTMLImageElement, name: string) => {
    stopCamera();
    const [w, h] = fit(img.naturalWidth, img.naturalHeight);
    const c = document.createElement('canvas');
    c.width = w;
    c.height = h;
    c.getContext('2d')!.drawImage(img, 0, 0, w, h);
    photo = c;
    photoName = name;
    draw(c, w, h);
    setAnswer(`${name} ready. Ask a question.`);
    askButton.disabled = false;
  };

  const loadUrl = (url: string, name: string) => new Promise<void>((resolve, reject) => {
    const img = new Image();
    img.onload = () => { showImage(img, name); resolve(); };
    img.onerror = () => reject(new Error('load'));
    img.src = url;
  });

  const snapshot = (): string | null => {
    let src: CanvasImageSource | null = photo;
    let w = photo?.width ?? 0;
    let h = photo?.height ?? 0;
    if (stream && video.videoWidth) {
      [w, h] = fit(video.videoWidth, video.videoHeight);
      src = video;
    }
    if (!src || !w) return null;
    const c = document.createElement('canvas');
    c.width = w;
    c.height = h;
    c.getContext('2d')!.drawImage(src, 0, 0, w, h);
    if (stream) { photo = c; photoName = 'Camera photo'; }
    return c.toDataURL('image/jpeg', 0.85);
  };

  const ask = async (q: string, live = false): Promise<LookResult | null> => {
    const image = snapshot();
    if (!image) { setAnswer('Choose a sample photo, upload one, or turn on your camera first.'); return null; }
    busy = true;
    askButton.disabled = true;
    if (!live) setAnswer('Looking…');
    try {
      const res = await fetch('/api/look', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ image, question: q }),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        setAnswer(data.error ?? data.detail ?? 'Something went wrong. Try again.');
        return null;
      }
      const result = data as LookResult;
      if (stream && photo) draw(null, photo.width, photo.height, result.boxes);
      else if (photo) draw(photo, photo.width, photo.height, result.boxes);
      return result;
    } catch {
      setAnswer('Couldn’t reach the Glimpse demo server. Check your connection and try again.');
      return null;
    } finally {
      busy = false;
      askButton.disabled = false;
    }
  };

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    const q = question.value.trim() || 'What’s in front of me?';
    const result = await ask(q);
    if (result) {
      setAnswer(result.answer, result.kind === 'refused'
        ? 'Answered by Glimpse’s safety rule, without sending the photo.'
        : `Answered in ${(result.ms / 1000).toFixed(1)} s by Gemini on Vertex AI.`);
      say(result.answer);
    }
  });

  root.querySelectorAll<HTMLButtonElement>('[data-demo-q]').forEach((chip) => {
    chip.addEventListener('click', () => {
      question.value = chip.dataset.demoQ ?? '';
      form.requestSubmit();
    });
  });

  root.querySelectorAll<HTMLButtonElement>('[data-demo-sample]').forEach((b) => {
    b.addEventListener('click', async () => {
      try {
        await loadUrl(b.dataset.demoSample!, b.dataset.demoName ?? 'Sample photo');
        if (b.dataset.demoPrompt) { question.value = b.dataset.demoPrompt; form.requestSubmit(); }
      } catch { setAnswer('That sample didn’t load. Try again.'); }
    });
  });

  fileInput.addEventListener('change', () => {
    const file = fileInput.files?.[0];
    if (!file) return;
    const url = URL.createObjectURL(file);
    loadUrl(url, 'Your photo').catch(() => setAnswer('That file isn’t a photo I can read.')).finally(() => URL.revokeObjectURL(url));
  });

  function stopCamera() {
    stopLive();
    if (stream && photo) draw(photo, photo.width, photo.height); // keep the last camera photo on screen
    stream?.getTracks().forEach((t) => t.stop());
    stream = null;
    video.hidden = true;
    canvas.classList.remove('demo__overlay');
    cameraButton.textContent = 'Use my camera';
    cameraButton.setAttribute('aria-pressed', 'false');
    liveButton.hidden = true;
  }

  cameraButton.addEventListener('click', async () => {
    if (stream) { stopCamera(); setAnswer('Camera off.'); return; }
    if (!navigator.mediaDevices?.getUserMedia) { setAnswer('This browser can’t share its camera. Upload a photo instead.'); return; }
    try {
      stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } }, audio: false });
      video.srcObject = stream;
      await video.play();
      video.hidden = false;
      canvas.classList.add('demo__overlay');
      photo = null;
      draw(null, ...fit(video.videoWidth || 640, video.videoHeight || 480));
      cameraButton.textContent = 'Turn camera off';
      cameraButton.setAttribute('aria-pressed', 'true');
      liveButton.hidden = false;
      askButton.disabled = false;
      setAnswer('Camera on. Ask a question to take a photo, or start Live View.');
    } catch {
      setAnswer('Camera permission was not given. You can still upload a photo or try a sample.');
    }
  });

  function stopLive() {
    if (liveTimer !== undefined) window.clearInterval(liveTimer);
    liveTimer = undefined;
    liveButton.textContent = `Start Live View (${LIVE_SECONDS} s)`;
    liveButton.setAttribute('aria-pressed', 'false');
  }

  liveButton.addEventListener('click', () => {
    if (liveTimer !== undefined) { stopLive(); setAnswer('Live View off.'); return; }
    liveEnds = Date.now() + LIVE_SECONDS * 1000;
    lastLive = '';
    liveButton.textContent = 'Stop Live View';
    liveButton.setAttribute('aria-pressed', 'true');
    setAnswer(`Live View on for ${LIVE_SECONDS} seconds. I’ll speak when what I see changes.`);
    const tick = async () => {
      if (Date.now() > liveEnds) { stopLive(); setAnswer('Live View ended.'); return; }
      if (busy) return;
      const result = await ask('What’s in front of me?', true);
      if (result && result.answer !== lastLive) {
        lastLive = result.answer;
        setAnswer(result.answer, 'Live View');
        say(result.answer);
      }
    };
    void tick();
    liveTimer = window.setInterval(tick, LIVE_EVERY_MS);
  });

  document.addEventListener('visibilitychange', () => { if (document.hidden) stopCamera(); });
}
