import { useEffect, useRef, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { IdentityLayout } from '../identity/IdentityPages';
import { get, post, put } from '../identity/api';
import { Load, PageHeading, Paging, Pill } from './course-ui';
import certificateArtwork from '../assets/certificate-preview.png';

type Certificate = { id: string; courseTitle: string; issuedAt: string; revoked: boolean };
type Candidate = { id: number; name: string };
type Points = { studentId: number; studentName: string; assignmentMarks: number; assignmentMax: number;
  quizMarks: number; quizMax: number };

export function PublicCertificate() {
  const [result, setResult] = useState<Certificate>();
  return <IdentityLayout title="Verify a certificate" intro="Check the certificate ID shown on the PDF." centered>
    <img className="certificate-art" src={certificateArtwork} alt="" width={750} height={500} />
    <AuthForm label="Verify certificate" onSubmit={async (fields) => {
      setResult(undefined);
      setResult(await get<Certificate>(`/certificates/verify?id=${encodeURIComponent(String(fields.get('id')).trim())}`));
    }}><label>Certificate ID<input name="id" required maxLength={36} /></label></AuthForm>
    {result && <p role="status">{result.courseTitle} · {result.revoked ? 'Revoked' : 'Valid'} ·
      {' '}issued {new Date(result.issuedAt).toLocaleDateString()}</p>}
  </IdentityLayout>;
}

export function Gradebook({ course, scope }: { course: string; scope: 'teacher' | 'admin' }) {
  const path = `/${scope}/courses/${course}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <>
    <PageHeading title="Course gradebook" description="Released manual grades and best submitted online quiz scores.">
      <a href={`${path}/assessments`}>Back to assessments</a>
      {scope === 'teacher' && <a className="button-outline" href={`/api/v1${path}/gradebook.csv?after=${encodeURIComponent(after)}`}>Export current page</a>}
    </PageHeading>
    <Load<Points[]> endpoint={`${path}/gradebook?after=${encodeURIComponent(after)}`}>{(rows) => <>
      <div className="workspace-panel table-scroll">
        {!rows.length ? <p>No enrolled students on this page.</p> : <table className="workspace-table">
          <thead><tr><th>Student</th><th>Assignment points</th><th>Quiz points</th></tr></thead>
          <tbody>{rows.map((row) => <tr key={row.studentId}><td>{row.studentName}</td>
            <td>{row.assignmentMarks} / {row.assignmentMax}</td><td>{row.quizMarks} / {row.quizMax}</td></tr>)}</tbody>
        </table>}
      </div>
      <Paging previous={after !== '0' ? `${path}/gradebook` : undefined}
        next={rows.length === 100 ? `${path}/gradebook?after=${rows.at(-1)!.studentId}` : undefined} />
    </>}</Load>
  </>;
}

export function Certificates({ scope, course }: { scope: 'admin' | 'student'; course: string }) {
  const path = `/${scope}/courses/${course}`;
  const endpoint = `${path}/certificates`;
  return <>
    <PageHeading title="Course certificates"><a href={path}>Back to course</a></PageHeading>
    {scope === 'admin' && <>
      <section className="workspace-panel edit-panel">
        <h2>Completion policy</h2>
        <p>Requires completion of every published lesson, released results for each published assignment,
          and a passing attempt on each published quiz. Set the institution’s minimum quiz score before issuing.</p>
        <AuthForm label="Save completion policy" onSubmit={async (fields) => {
          await put(`${path}/certificate-policy`, { quizPassPercent: Number(fields.get('pass')) });
          return 'Completion policy saved.';
        }}><label>Minimum quiz percentage<input name="pass" type="number" min={0} max={100} required /></label></AuthForm>
      </section>
      <section className="workspace-panel edit-panel">
        <h2>Issue certificate</h2>
        <Load<Candidate[]> endpoint={`${endpoint}/candidates`}>{(candidates) => !candidates.length
          ? <p>No active enrolled students.</p> : <AuthForm label="Issue if eligible" onSubmit={async (fields) => {
            if (!confirm('Issue a completion certificate if the student meets the policy?')) return;
            await post(endpoint, { studentId: Number(fields.get('student')) });
            location.reload();
          }}><label>Student<select name="student" required>
            <option value="">Choose student</option>{candidates.map((person) =>
              <option key={person.id} value={person.id}>{person.name} (ID {person.id})</option>)}
          </select></label></AuthForm>}</Load>
      </section>
    </>}
    <section className="workspace-panel">
      <h2>{scope === 'admin' ? 'Issued certificates' : 'My certificates'}</h2>
      <Load<Certificate[]> endpoint={endpoint}>{(items) => !items.length ? <p>No certificates issued.</p>
        : <ul>{items.map((item) => <CertificateRow key={item.id} item={item} endpoint={endpoint} admin={scope === 'admin'} />)}</ul>}</Load>
    </section>
  </>;
}

function CertificateRow({ item, endpoint, admin }: { item: Certificate; endpoint: string; admin: boolean }) {
  const [download, setDownload] = useState<string>();
  const [preview, setPreview] = useState<Blob>();
  const downloadEndpoint = `/student/certificates/${item.id}/download`;
  return <li>
    <p>{item.id} · {new Date(item.issuedAt).toLocaleDateString()} <Pill>{item.revoked ? 'Revoked' : 'Issued'}</Pill></p>
    {!item.revoked && (admin ? <AuthForm label="Revoke certificate" onSubmit={async () => {
      if (!confirm('Revoke this certificate? Public verification will show it as revoked.')) return;
      await post(`${endpoint}/${item.id}/revoke`);
      location.reload();
    }} /> : <AuthForm label="Request certificate download" onSubmit={async () => {
      setDownload((await get<{ url: string }>(downloadEndpoint)).url);
    }} />)}
    {!admin && !item.revoked && <div className="certificate-preview">
      {preview ? <>
        <button type="button" onClick={() => setPreview(undefined)}>Close preview</button>
        <CertificatePdfPreview pdf={preview} />
      </> : <AuthForm label="Preview certificate" onSubmit={async () => {
        const { url } = await get<{ url: string }>(downloadEndpoint);
        try {
          const response = await fetch(url, { credentials: 'omit', referrerPolicy: 'no-referrer', cache: 'no-store' });
          if (!response.ok || !navigator.pdfViewerEnabled) throw new Error();
          setPreview(new Blob([await response.arrayBuffer()], { type: 'application/pdf' }));
        } catch {
          setDownload(url);
          return 'Preview is unavailable. Use the PDF download instead.';
        }
      }} />}
      {download && <p><a className="button-outline" href={download} rel="noreferrer">Download certificate PDF</a></p>}
    </div>}
  </li>;
}

function CertificatePdfPreview({ pdf }: { pdf: Blob }) {
  const frame = useRef<HTMLIFrameElement>(null);
  useEffect(() => {
    const url = URL.createObjectURL(pdf);
    if (frame.current) frame.current.src = url;
    return () => URL.revokeObjectURL(url);
  }, [pdf]);
  return <iframe ref={frame} className="certificate-pdf" title="Issued certificate PDF preview" />;
}
