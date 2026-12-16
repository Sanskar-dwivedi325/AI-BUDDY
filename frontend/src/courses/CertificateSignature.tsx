import { useCallback, useEffect, useRef, useState } from 'react';
import type { PointerEvent, ReactNode } from 'react';
import { ApiError, putForm, remove } from '../identity/api';
import { AuthForm } from '../identity/AuthForm';
import { Load } from './course-ui';
import { cropSignatureInk, prepareSignaturePhoto } from './signature-image';
import certificateDemo from '../assets/certificate-alignment-demo.png';

type SignatureMode = 'draw' | 'upload' | 'saved';

// The PDF places a 204 × 69 pt signature box above the teacher's signature line.
const slotWidth = 612;
const slotHeight = 207;
const center = { x: 0, y: 0 };
const minZoom = 25;
const maxZoom = 150;

export function CertificateSignature({ onSignature, savedImage }: {
  onSignature: (image: Blob | undefined) => void; savedImage?: string;
}) {
  const [choice, setChoice] = useState<SignatureMode>();
  const mode = choice ?? (savedImage ? 'saved' : 'draw');
  const canvas = useRef<HTMLCanvasElement>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const uploadRevision = useRef(0);
  const pointer = useRef<number | null>(null);
  const stroke = useRef(center);
  const [hasInk, setHasInk] = useState(false);
  const [source, setSource] = useState<HTMLCanvasElement>();
  const [cleaned, setCleaned] = useState<HTMLCanvasElement>();
  const [uploading, setUploading] = useState(false);
  const [uploadError, setUploadError] = useState('');

  function resetPlacement() {
    setSource(undefined);
    onSignature(undefined);
  }

  function clear() {
    const pad = canvas.current;
    if (pad) pad.getContext('2d')?.clearRect(0, 0, pad.width, pad.height);
    pointer.current = null;
    setHasInk(false);
    resetPlacement();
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
    setHasInk(true);
  }

  function select(next: SignatureMode) {
    if (mode === next) return;
    uploadRevision.current++;
    clear();
    setCleaned(undefined);
    setUploading(false);
    setUploadError('');
    setChoice(next);
  }

  async function upload(file?: File) {
    if (!file) return;
    const request = ++uploadRevision.current;
    clear();
    setChoice('upload');
    setCleaned(undefined);
    setUploadError('');
    setUploading(true);
    try {
      const ready = await prepareSignaturePhoto(file);
      if (request === uploadRevision.current) setCleaned(ready);
    } catch (error) {
      if (request === uploadRevision.current) {
        setUploadError(error instanceof Error ? error.message : 'Choose another signature image.');
      }
    } finally {
      if (request === uploadRevision.current) setUploading(false);
    }
  }

  return <>
    <input type="hidden" name="signatureMode" value={mode} />
    <input type="file" hidden ref={fileInput} aria-label="Signature image file" accept="image/png,image/jpeg"
      onChange={event => {
        const file = event.currentTarget.files?.[0];
        event.currentTarget.value = '';
        void upload(file);
      }} />
    <div className="workspace-actions" role="group" aria-label="Signature method">
      <button type="button" className="button-outline" aria-pressed={mode === 'draw'}
        onClick={() => select('draw')}>Draw signature</button>
      <button type="button" className="button-outline" onClick={() => fileInput.current?.click()}>
        {mode === 'upload' ? 'Choose another image' : 'Upload signature'}
      </button>
      {savedImage && <button type="button" className="button-outline" aria-pressed={mode === 'saved'}
        onClick={() => select('saved')}>Use saved signature</button>}
    </div>
    {mode === 'saved' ? <DemoCertificate>
      <img className="signature-placement-slot saved-demo-signature" src={savedImage} alt="Your saved signature placement" />
    </DemoCertificate> : <>
      {mode === 'draw' && <div hidden={!!source}>
        <canvas className="certificate-signature-pad" ref={canvas} width={600} height={180}
          aria-label="Draw your signature using a mouse, pen, or touch"
          onPointerDown={event => {
            if (pointer.current !== null || event.button !== 0) return;
            setChoice('draw');
            setHasInk(false);
            pointer.current = event.pointerId;
            event.currentTarget.setPointerCapture(event.pointerId);
            draw(event, true);
          }}
          onPointerMove={event => { if (pointer.current === event.pointerId) draw(event); }}
          onPointerUp={finish} onPointerCancel={finish} onLostPointerCapture={finish} />
        <small>Use a mouse, pen, or touch to sign in the box.</small>
        <div className="workspace-actions">
          <button type="button" className="button-outline" onClick={clear}>Clear signature</button>
          <button type="button" disabled={!hasInk} onClick={() => {
            if (canvas.current) setSource(cropSignatureInk(canvas.current));
          }}>Align on certificate</button>
        </div>
      </div>}
      {mode === 'upload' && <>
        {uploading && <p role="status">Removing the image background…</p>}
        {uploadError && <p role="alert" className="form-error">{uploadError}</p>}
        {cleaned && !source && <BackgroundReview image={cleaned} onContinue={() => setSource(cleaned)} />}
      </>}
      {source && <SignaturePlacement source={source} onSignature={onSignature} onBack={resetPlacement}
        backLabel={mode === 'upload' ? 'Back to background review' : 'Back to drawing'} />}
      {source && <label className="checkbox"><input type="checkbox" required />I’m authorized to use this signature.</label>}
    </>}
  </>;
}

function BackgroundReview({ image, onContinue }: { image: HTMLCanvasElement; onContinue: () => void }) {
  const preview = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    preview.current?.getContext('2d')?.drawImage(image, 0, 0);
  }, [image]);

  return <div className="signature-background-review">
    <strong>Review background removal</strong>
    <small>The checkerboard shows transparency. If paper or shadows are still visible, choose another image.</small>
    <div className="signature-transparency">
      <canvas ref={preview} width={image.width} height={image.height} aria-label="Signature with background removed" />
    </div>
    <button type="button" onClick={onContinue}>Background looks good — continue</button>
  </div>;
}

function DemoCertificate({ children }: { children: ReactNode }) {
  return <figure className="signature-demo">
    <figcaption>Demo certificate</figcaption>
    <div className="signature-demo-sheet">
      <img src={certificateDemo} alt="Sample AI Buddy certificate with the signature above the teacher signature line" />
      {children}
    </div>
  </figure>;
}

function signatureSize(source: HTMLCanvasElement, zoom: number) {
  const scale = Math.min(slotWidth / source.width, slotHeight / source.height) * .64 * zoom / 100;
  return { width: source.width * scale, height: source.height * scale };
}

function positionLimits(source: HTMLCanvasElement, zoom: number) {
  const { width, height } = signatureSize(source, zoom);
  return { x: Math.floor((slotWidth - width) / 2) - 2, y: Math.floor((slotHeight - height) / 2) - 2 };
}

function bounded(value: number, limit: number) {
  return Math.max(-limit, Math.min(limit, Math.round(value)));
}

function SignaturePlacement({ source, onSignature, onBack, backLabel }: {
  source: HTMLCanvasElement; onSignature: (image: Blob | undefined) => void; onBack: () => void; backLabel: string;
}) {
  const preview = useRef<HTMLCanvasElement>(null);
  const revision = useRef(0);
  const drag = useRef<{ pointer: number; startX: number; startY: number; x: number; y: number }>(null);
  const [zoom, setZoom] = useState(100);
  const [offset, setOffset] = useState(center);
  const limits = positionLimits(source, zoom);

  function position(x: number, y: number) {
    const next = { x: bounded(x, limits.x), y: bounded(y, limits.y) };
    if (next.x === offset.x && next.y === offset.y) return;
    revision.current++;
    onSignature(undefined);
    setOffset(next);
  }

  const changeZoom = useCallback((next: number) => {
    if (next === zoom) return;
    revision.current++;
    onSignature(undefined);
    const bounds = positionLimits(source, next);
    setOffset(current => ({ x: bounded(current.x, bounds.x), y: bounded(current.y, bounds.y) }));
    setZoom(next);
  }, [source, zoom, onSignature]);

  useEffect(() => {
    const canvas = preview.current;
    const context = canvas?.getContext('2d');
    if (!canvas || !context) return;
    const { width, height } = signatureSize(source, zoom);
    context.clearRect(0, 0, slotWidth, slotHeight);
    context.drawImage(source, (slotWidth - width) / 2 + offset.x, (slotHeight - height) / 2 + offset.y, width, height);
    const request = ++revision.current;
    let current = true;
    canvas.toBlob(image => {
      if (current && request === revision.current) onSignature(image ?? undefined);
    }, 'image/png');
    return () => { current = false; };
  }, [source, zoom, offset, onSignature]);

  useEffect(() => {
    const canvas = preview.current;
    if (!canvas) return;
    function wheel(event: WheelEvent) {
      if (document.activeElement !== canvas || !event.deltaY) return;
      event.preventDefault();
      changeZoom(Math.max(minZoom, Math.min(maxZoom, zoom + (event.deltaY < 0 ? 5 : -5))));
    }
    canvas.addEventListener('wheel', wheel, { passive: false });
    return () => canvas.removeEventListener('wheel', wheel);
  }, [changeZoom, zoom]);

  return <div className="signature-editor">
    <DemoCertificate>
      <canvas className="signature-placement-slot signature-placement-pad" ref={preview}
        width={slotWidth} height={slotHeight} tabIndex={0} aria-label="Signature placement on demo certificate"
        onPointerDown={event => {
          if (event.button !== 0) return;
          drag.current = { pointer: event.pointerId, startX: event.clientX, startY: event.clientY, ...offset };
          event.currentTarget.focus();
          event.currentTarget.setPointerCapture(event.pointerId);
        }}
        onPointerMove={event => {
          const start = drag.current;
          if (start?.pointer !== event.pointerId) return;
          const bounds = event.currentTarget.getBoundingClientRect();
          position(start.x + (event.clientX - start.startX) * slotWidth / bounds.width,
            start.y + (event.clientY - start.startY) * slotHeight / bounds.height);
        }}
        onLostPointerCapture={() => { drag.current = null; }} />
    </DemoCertificate>
    <div className="signature-adjustments">
      <small>Drag within the outlined area. Focus it and scroll to zoom, or use the sliders.</small>
      <label>Zoom ({zoom}%)<input type="range" min={minZoom} max={maxZoom} value={zoom}
        onChange={event => changeZoom(Number(event.target.value))} /></label>
      <label>Move left or right<input type="range" min={-limits.x} max={limits.x} value={offset.x}
        onChange={event => position(Number(event.target.value), offset.y)} /></label>
      <label>Move up or down<input type="range" min={-limits.y} max={limits.y} value={offset.y}
        onChange={event => position(offset.x, Number(event.target.value))} /></label>
      <div className="workspace-actions">
        <button type="button" className="button-outline" onClick={() => position(0, 0)}>Center signature</button>
        <button type="button" className="button-outline" onClick={onBack}>{backLabel}</button>
      </div>
    </div>
  </div>;
}

export function SavedSignatureSettings({ scope }: { scope: 'teacher' | 'admin' }) {
  const endpoint = `/${scope}/certificates/signature`;
  const [drawn, setDrawn] = useState<Blob>();
  return <section id="saved-signature" className="workspace-panel edit-panel certificate-signature">
    <h2>My saved signature</h2>
    <p>Draw or upload your signature, then align it before saving. Future certificates will reuse that placement.</p>
    <Load<{ saved: boolean }> endpoint={endpoint}>{({ saved }) => <>
      {saved && <details><summary>Preview current saved placement</summary>
        <DemoCertificate>
          <img className="signature-placement-slot saved-demo-signature" src={`/api/v1${endpoint}/image`}
            alt="Your saved signature placement" />
        </DemoCertificate>
      </details>}
      <AuthForm label={saved ? 'Replace saved signature' : 'Save signature'} submitDisabled={!drawn} onSubmit={async () => {
        await saveSignature(endpoint, drawn);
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
  if (!drawn) throw new ApiError(400, 'Draw or upload a signature, then align it on the demo certificate before continuing.');
  return drawn;
}

export async function saveSignature(endpoint: string, signature: Blob | undefined) {
  const body = new FormData();
  body.set('signature', signatureImage(signature), 'signature.png');
  await putForm(endpoint, body);
}
