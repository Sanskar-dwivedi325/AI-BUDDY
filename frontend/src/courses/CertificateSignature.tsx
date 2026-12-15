import { useEffect, useRef, useState } from 'react';
import type { PointerEvent } from 'react';
import { ApiError, putForm, remove } from '../identity/api';
import { AuthForm } from '../identity/AuthForm';
import { Load } from './course-ui';

export function CertificateSignature({ onSignature, saved = false }: {
  onSignature: (image: Blob | undefined) => void; saved?: boolean;
}) {
  const [mode, setMode] = useState('draw');
  const canvas = useRef<HTMLCanvasElement>(null);
  const pointer = useRef<number | null>(null);
  const stroke = useRef({ x: 0, y: 0 });
  const revision = useRef(0);

  function clear() {
    const pad = canvas.current;
    if (pad) pad.getContext('2d')?.clearRect(0, 0, pad.width, pad.height);
    revision.current++;
    pointer.current = null;
    onSignature(undefined);
  }

  function draw(event: PointerEvent<HTMLCanvasElement>, start = false) {
    const pad = event.currentTarget;
    const bounds = pad.getBoundingClientRect();
    const point = { x: (event.clientX - bounds.left) * pad.width / bounds.width,
      y: (event.clientY - bounds.top) * pad.height / bounds.height };
    const context = pad.getContext('2d');
    if (!context) return;
    context.strokeStyle = '#341b2a';
    context.lineWidth = 3;
    context.lineCap = 'round';
    context.beginPath();
    context.moveTo(start ? point.x - .5 : stroke.current.x, start ? point.y : stroke.current.y);
    context.lineTo(point.x, point.y);
    context.stroke();
    stroke.current = point;
  }

  function finish(event: PointerEvent<HTMLCanvasElement>) {
    if (pointer.current !== event.pointerId) return;
    pointer.current = null;
    const request = ++revision.current;
    event.currentTarget.toBlob(image => {
      if (request === revision.current) onSignature(image ?? undefined);
    }, 'image/png');
  }

  return <>
    <label>Signature method
      <select name="signatureMode" value={mode} onChange={event => {
        clear();
        setMode(event.currentTarget.value);
      }}>
        <option value="draw">Draw a signature</option>
        <option value="upload">Upload and adjust a signature</option>
        {saved && <option value="saved">Use my saved signature</option>}
      </select>
    </label>
    {mode === 'draw' ? <>
      <canvas className="certificate-signature-pad" ref={canvas} width={600} height={180}
        aria-label="Draw your signature using a mouse, pen, or touch"
        onPointerDown={event => {
          if (pointer.current !== null || event.button !== 0) return;
          revision.current++;
          onSignature(undefined);
          pointer.current = event.pointerId;
          event.currentTarget.setPointerCapture(event.pointerId);
          draw(event, true);
        }}
        onPointerMove={event => { if (pointer.current === event.pointerId) draw(event); }}
        onPointerUp={finish} onPointerCancel={finish} onLostPointerCapture={finish} />
      <button type="button" className="button-outline" onClick={clear}>Clear signature</button>
      <small>Use a mouse, pen, or touch to sign in the box.</small>
    </> : mode === 'upload' ? <SignatureUpload onSignature={onSignature} />
      : <small>Your saved signature will be applied to this certificate only.</small>}
    <label className="checkbox"><input type="checkbox" required />I’m authorized to use this signature.</label>
  </>;
}

function SignatureUpload({ onSignature }: { onSignature: (image: Blob | undefined) => void }) {
  const preview = useRef<HTMLCanvasElement>(null);
  const revision = useRef(0);
  const [source, setSource] = useState<HTMLCanvasElement>();
  const [error, setError] = useState('');
  const [zoom, setZoom] = useState(100);
  const [x, setX] = useState(0);
  const [y, setY] = useState(0);
  const [applied, setApplied] = useState(false);

  function invalidate() {
    revision.current++;
    setApplied(false);
    onSignature(undefined);
  }

  async function load(file: File | undefined) {
    invalidate();
    const request = revision.current;
    setSource(undefined);
    setError('');
    setZoom(100);
    setX(0);
    setY(0);
    if (!file) return;
    try {
      if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 2 * 1024 * 1024) throw new Error();
      const bitmap = await createImageBitmap(file);
      try {
        if (Math.max(bitmap.width, bitmap.height) > 4096) throw new Error();
        const trimmed = trimSignature(bitmap);
        if (request === revision.current) setSource(trimmed);
      } finally {
        bitmap.close();
      }
    } catch {
      if (request === revision.current) setError('Choose a PNG or JPEG up to 2 MB with visible ink on a light or transparent background.');
    }
  }

  useEffect(() => {
    const canvas = preview.current;
    const context = canvas?.getContext('2d');
    if (!source || !canvas || !context) return;
    const scale = Math.min(420 / source.width, 130 / source.height) * zoom / 100;
    const width = source.width * scale;
    const height = source.height * scale;
    context.fillStyle = '#fff';
    context.fillRect(0, 0, canvas.width, canvas.height);
    context.drawImage(source, (canvas.width - width) / 2 + x, (canvas.height - height) / 2 + y, width, height);
  }, [source, zoom, x, y]);

  return <div className="signature-editor">
    <label>Signature image<input type="file" accept="image/png,image/jpeg" onChange={event => void load(event.target.files?.[0])} /></label>
    {error && <p role="alert" className="form-error">{error}</p>}
    {source && <>
      <canvas className="certificate-signature-pad" ref={preview} width={600} height={204} aria-label="Adjusted signature preview" />
      <label>Zoom ({zoom}%)<input type="range" min={25} max={150} value={zoom}
        onChange={event => { invalidate(); setZoom(Number(event.target.value)); }} /></label>
      <label>Move left or right<input type="range" min={-130} max={130} value={x}
        onChange={event => { invalidate(); setX(Number(event.target.value)); }} /></label>
      <label>Move up or down<input type="range" min={-38} max={38} value={y}
        onChange={event => { invalidate(); setY(Number(event.target.value)); }} /></label>
      <div className="workspace-actions">
        <button type="button" className="button-outline" onClick={() => { invalidate(); setX(0); setY(0); }}>Center signature</button>
        <button type="button" onClick={() => {
          const request = ++revision.current;
          preview.current?.toBlob(image => {
            if (request !== revision.current) return;
            onSignature(image ?? undefined);
            setApplied(!!image);
          }, 'image/png');
        }}>Apply adjustments</button>
      </div>
      {applied && <p role="status">Signature adjustments applied.</p>}
    </>}
  </div>;
}

function trimSignature(bitmap: ImageBitmap): HTMLCanvasElement {
  const scale = Math.min(1, 1000 / Math.max(bitmap.width, bitmap.height));
  const sample = document.createElement('canvas');
  sample.width = Math.max(1, Math.round(bitmap.width * scale));
  sample.height = Math.max(1, Math.round(bitmap.height * scale));
  const context = sample.getContext('2d')!;
  context.drawImage(bitmap, 0, 0, sample.width, sample.height);
  const pixels = context.getImageData(0, 0, sample.width, sample.height).data;
  let left = sample.width, top = sample.height, right = -1, bottom = -1;
  for (let y = 0; y < sample.height; y++) {
    for (let x = 0; x < sample.width; x++) {
      const i = (y * sample.width + x) * 4;
      if (pixels[i + 3] < 40 || Math.min(pixels[i], pixels[i + 1], pixels[i + 2]) > 180) continue;
      left = Math.min(left, x);
      right = Math.max(right, x);
      top = Math.min(top, y);
      bottom = Math.max(bottom, y);
    }
  }
  if (right < left) throw new Error('No signature ink was found.');
  const result = document.createElement('canvas');
  result.width = right - left + 1;
  result.height = bottom - top + 1;
  result.getContext('2d')!.drawImage(sample, left, top, result.width, result.height, 0, 0, result.width, result.height);
  return result;
}

export function SavedSignatureSettings({ scope }: { scope: 'teacher' | 'admin' }) {
  const endpoint = `/${scope}/certificates/signature`;
  const [drawn, setDrawn] = useState<Blob>();
  return <section id="saved-signature" className="workspace-panel edit-panel certificate-signature">
    <h2>My saved signature</h2>
    <p>Save your signature privately and choose it when issuing a certificate. Replacing or removing it does not change issued PDFs.</p>
    <Load<{ saved: boolean }> endpoint={endpoint}>{({ saved }) => <>
      {saved && <img className="saved-signature-image" src={`/api/v1${endpoint}/image`} alt="Your saved certificate signature" />}
      <AuthForm label={saved ? 'Replace saved signature' : 'Save signature'} onSubmit={async () => {
        const image = signatureImage(drawn);
        const body = new FormData();
        body.set('signature', image, 'signature.png');
        await putForm(endpoint, body);
        location.reload();
      }}>
        <CertificateSignature onSignature={setDrawn} />
      </AuthForm>
      {saved && <AuthForm label="Remove saved signature" onSubmit={async () => {
        if (!confirm('Remove your saved signature? Issued PDFs will not change.')) return;
        await remove(endpoint);
        location.reload();
      }} />}
    </>}</Load>
  </section>;
}

export function signatureImage(drawn: Blob | undefined): Blob {
  if (!drawn) throw new ApiError(400, 'Draw your signature or apply the uploaded signature adjustments before continuing.');
  return drawn;
}
