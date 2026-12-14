import { useRef, useState } from 'react';
import type { PointerEvent } from 'react';
import { ApiError } from '../identity/api';

export function CertificateSignature({ onSignature }: { onSignature: (image: Blob | undefined) => void }) {
  const [mode, setMode] = useState<'upload' | 'draw'>('upload');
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
    <label>Teacher signature
      <select value={mode} onChange={event => {
        clear();
        setMode(event.currentTarget.value === 'draw' ? 'draw' : 'upload');
      }}>
        <option value="upload">Upload a signature</option>
        <option value="draw">Draw a signature</option>
      </select>
    </label>
    {mode === 'upload' ? <label>Signature image (PNG or JPEG, up to 2 MB)
      <input type="file" name="signature" accept="image/png,image/jpeg" required />
    </label> : <>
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
      <small>Switch to Upload if you cannot use the drawing pad.</small>
    </>}
    <label className="checkbox"><input type="checkbox" required />I’m authorized to use this signature.</label>
  </>;
}

export function signatureImage(fields: FormData, drawn: Blob | undefined): Blob {
  const upload = fields.get('signature');
  const image = upload instanceof File && upload.size ? upload : drawn;
  if (!image) throw new ApiError(400, 'Upload or draw a teacher signature.');
  if (image.size > 2 * 1024 * 1024) throw new ApiError(400, 'The signature must be 2 MB or smaller.');
  return image;
}
