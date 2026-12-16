import { formatIndiaDate, formatIndiaTime } from '../india-time';
import { useEffect, useRef, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { IdentityLayout } from '../identity/IdentityPages';
import { ApiError, get, post, postForm } from '../identity/api';
import { certificateCriteria, humanStatus, Load, PageHeading, Paging, Pill } from './course-ui';
import { CertificateSignature, saveSignature, signatureImage } from './CertificateSignature';

export type Certificate = { id: string; courseTitle: string; issuedAt: string; revoked: boolean; replacesId?: string | null };
type Result = { completed: number; total: number; required: number | null };
type Status = 'NOT_ELIGIBLE' | 'ELIGIBLE' | 'ISSUED' | 'REVOKED';
export type Eligibility = Record<keyof typeof certificateCriteria, Result> & {
  certificateId?: string | null; meetsCriteria?: boolean;
  status: Status; policy: 'PERCENTAGE' | 'LEGACY' | 'UNCONFIGURED'; issuerName: string | null; issuedAt: string | null; issuanceMode: string | null;
};
type Candidate = { id: number; name: string; eligibility: Eligibility };
type Activity = { id: number; title: string; status: string };
type Learning = { studentName: string; eligibility: Eligibility; attendance: Activity[]; videos: Activity[] };
const statuses: Record<Status, string> = {
  NOT_ELIGIBLE: 'Not Eligible', ELIGIBLE: 'Eligible – Pending Issuance', ISSUED: 'Issued', REVOKED: 'Revoked',
};
type Points = { studentId: number; studentName: string; assignmentMarks: number; assignmentMax: number;
  quizMarks: number; quizMax: number; assignmentAveragePercent: number | null; quizAveragePercent: number | null;
  liveAttendancePercent: number | null; videoCompletionPercent: number | null };

export function PublicCertificate() {
  const id = new URLSearchParams(location.search).get('id') ?? '';
  const validLink = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(id);
  const [result, setResult] = useState<Certificate | 'invalid' | 'unavailable'>();
  useEffect(() => {
    if (!validLink) return;
    let active = true;
    void get<Certificate>(`/certificates/verify?id=${encodeURIComponent(id)}`).then(certificate => {
      if (active) setResult(certificate.revoked ? 'invalid' : certificate);
    }).catch((error: unknown) => {
      if (active) setResult(error instanceof ApiError && [400, 404].includes(error.status) ? 'invalid' : 'unavailable');
    });
    return () => { active = false; };
  }, [id, validLink]);
  return <IdentityLayout title="Certificate verification" intro="Scan or open the QR code on an AI Buddy certificate to verify it automatically." centered>
    {!id ? <p>Open the QR code printed on your certificate.</p>
      : !validLink || result === 'invalid' ? <p role="alert">This certificate is invalid or has been revoked.</p>
      : result === 'unavailable' ? <p role="alert">Verification is temporarily unavailable. Open the QR code again to retry.</p>
      : !result ? <p role="status">Checking certificate…</p>
      : <div role="status"><Pill tone="positive">Valid certificate</Pill>
        <h2>{result.courseTitle}</h2><p>Issued {formatIndiaDate(result.issuedAt)}</p>
      </div>}
  </IdentityLayout>;
}

export function Gradebook({ course, scope }: { course: string; scope: 'teacher' | 'admin' }) {
  const path = `/${scope}/courses/${course}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <>
    <PageHeading title="Course gradebook" description="Averages give equal weight to each released assignment grade or scored quiz. Live attendance counts marked lectures; video completion counts published videos.">
      <a href={`${path}/assessments`}>Back to assessments</a>
      {scope === 'teacher' && <a className="button-outline" href={`/api/v1${path}/gradebook.csv?after=${encodeURIComponent(after)}`}>Export current page</a>}
    </PageHeading>
    <Load<Points[]> endpoint={`${path}/gradebook?after=${encodeURIComponent(after)}`}>{(rows) => <>
      <div className="workspace-panel table-scroll">
        {!rows.length ? <p>No enrolled students on this page.</p> : <table className="workspace-table">
          <thead><tr><th scope="col">Student</th><th scope="col">Assignment average</th>
            <th scope="col">Quiz average</th><th scope="col">Live lecture attendance</th>
            <th scope="col">Course video completion</th></tr></thead>
          <tbody>{rows.map(row => <tr key={row.studentId}><th scope="row">{row.studentName}</th>
            <td>{gradePercent(row.assignmentAveragePercent)}</td><td>{gradePercent(row.quizAveragePercent)}</td>
            <td>{gradePercent(row.liveAttendancePercent)}</td><td>{gradePercent(row.videoCompletionPercent)}</td>
          </tr>)}</tbody>
        </table>}
      </div>
      <Paging previous={after !== '0' ? `${path}/gradebook` : undefined}
        next={rows.length === 100 ? `${path}/gradebook?after=${rows.at(-1)!.studentId}` : undefined} />
    </>}</Load>
  </>;
}

function gradePercent(value: number | null) {
  return value == null ? '—' : new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 }).format(value) + '%';
}

export function Certificates({ scope, course }: { scope: 'admin' | 'student' | 'teacher'; course: string }) {
  const path = `/${scope}/courses/${course}`;
  const endpoint = `${path}/certificates`;
  return <div className="certificate-workspace">
    <PageHeading title="Course certificates" description={scope === 'student'
      ? 'Review completion requirements and access your issued certificates.'
      : 'Review student eligibility and manage signed certificates.'}><a href={path}>Back to course</a>
      {scope !== 'student' && <a className="button-outline" href={`/${scope}/certificates#saved-signature`}>Manage saved signature</a>}
    </PageHeading>
    {scope === 'student' ? <Load<Eligibility> endpoint={`${endpoint}/status`} refreshMs={20_000}>
      {result => <section className="workspace-panel"><h2>Certificate eligibility</h2>
        <p><Pill>{statuses[result.status]}</Pill></p><CriteriaResults result={result} />
      </section>}
    </Load> : <CertificateRoster course={course} endpoint={endpoint} admin={scope === 'admin'} />}
    <section className="workspace-panel">
      <h2>{scope === 'student' ? 'My certificates' : 'Issued certificates'}</h2>
      <Load<Certificate[]> endpoint={endpoint}>{(items) => !items.length ? <p className="muted">No certificates issued.</p>
        : <ul className="certificate-records">{items.map((item) => <CertificateRow key={item.id} item={item} endpoint={endpoint} scope={scope} />)}</ul>}</Load>
    </section>
  </div>;
}

function CertificateRoster({ course, endpoint, admin }: { course: string; endpoint: string; admin: boolean }) {
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  const [saved, setSaved] = useState(false);
  const [signatureVersion, setSignatureVersion] = useState(0);
  const signatureEndpoint = `/${admin ? 'admin' : 'teacher'}/certificates/signature`;
  useEffect(() => {
    let active = true;
    void get<{ saved: boolean }>(signatureEndpoint)
      .then(result => { if (active && result.saved) setSaved(true); })
      .catch(() => { /* Drawing remains available. */ });
    return () => { active = false; };
  }, [signatureEndpoint]);
  return <section className="workspace-panel certificate-roster">
    <header className="panel-heading"><h2>Student certificate status</h2>
      {admin && <a href={`/admin/courses/${course}/edit#certificate-eligibility`}>Edit eligibility criteria</a>}
    </header>
    <Load<Candidate[]> endpoint={`${endpoint}/candidates?after=${encodeURIComponent(after)}`} refreshMs={20_000}>
      {rows => <>
        {rows.length ? <div className="table-scroll"><table className="workspace-table">
          <thead><tr><th>Student</th><th>Status</th><th>Issuance</th></tr></thead>
          <tbody>{rows.map(({ id, name, eligibility }) => {
            const reissueOf = eligibility.status === 'REVOKED' ? eligibility.certificateId : undefined;
            const eligible = eligibility.meetsCriteria ?? eligibility.status === 'ELIGIBLE';
            const override = !eligible && admin;
            const canIssue = eligibility.status !== 'ISSUED' && (eligible || override)
              && (eligibility.status !== 'REVOKED' || !!reissueOf);
            return <tr key={id}><td>{name}</td><td><Pill>{statuses[eligibility.status]}</Pill>
              <details><summary>View criteria</summary><CriteriaResults result={eligibility} /></details>
            </td><td>{eligibility.issuedAt && <p>
              {eligibility.issuerName} · {formatIndiaTime(eligibility.issuedAt)} ·{' '}
              {eligibility.issuanceMode === 'LEGACY' ? 'Legacy record' : humanStatus(eligibility.issuanceMode ?? '')}
            </p>}
              {!admin && eligibility.status === 'ISSUED' && eligibility.certificateId &&
                <CertificateActions endpoint={`${endpoint}/${eligibility.certificateId}/download`} />}
              {canIssue && <IssueCertificate key={reissueOf ?? 'new'} endpoint={endpoint} studentId={id}
                name={name} override={override} reissueOf={reissueOf ?? undefined} saved={saved}
                signatureEndpoint={signatureEndpoint} signatureVersion={signatureVersion}
                onSaved={() => {
                  setSaved(true);
                  setSignatureVersion(version => version + 1);
                }} />}
            </td></tr>;
          })}</tbody>
        </table></div> : <p>No active enrolled students.</p>}
        <Paging previous={after !== '0' ? endpoint : undefined}
          next={rows.length === 100 ? `${endpoint}?after=${rows.at(-1)!.id}` : undefined} />
      </>}
    </Load>
  </section>;
}

function IssueCertificate({ endpoint, studentId, name, override, reissueOf, saved, signatureEndpoint,
  signatureVersion, onSaved }: {
  endpoint: string; studentId: number; name: string; override: boolean; reissueOf?: string; saved: boolean;
  signatureEndpoint: string; signatureVersion: number; onSaved: () => void;
}) {
  const [drawn, setDrawn] = useState<Blob>();
  const action = reissueOf ? 'Reissue' : 'Issue';
  const label = override ? `${action} with admin override` : `${action} certificate`;
  return <details className="certificate-signature">
    <summary>{label}</summary>
    <AuthForm label={`Confirm ${label.toLowerCase()}`}
      secondaryAction={drawn ? { label: saved ? 'Replace saved signature' : 'Save signature', value: 'saveSignature' } : undefined}
      onSubmit={async fields => {
        if (fields.get('formAction') === 'saveSignature') {
          if (saved && !confirm('Replace your saved signature? Issued PDFs will not change.')) return;
          await saveSignature(signatureEndpoint, drawn);
          onSaved();
          return 'Signature saved privately. No certificate was issued.';
        }
        const useSavedSignature = fields.get('signatureMode') === 'saved';
        const image = useSavedSignature ? undefined : signatureImage(drawn);
        const condition = override ? ' despite unmet eligibility requirements' : '';
        if (!confirm(`${action} a certificate for ${name}${condition}?`)) return;
        const data = new FormData();
        data.set('certificate', new Blob([JSON.stringify({ studentId, override, reissueOf, useSavedSignature })], { type: 'application/json' }));
        if (image) data.set('signature', image, 'signature.png');
        await postForm(endpoint, data);
        location.reload();
      }}>
      {reissueOf && <p>The replacement will have a new ID. The revoked ID will remain invalid.</p>}
      <CertificateSignature onSignature={setDrawn}
        savedImage={saved ? `/api/v1${signatureEndpoint}/image?v=${signatureVersion}` : undefined} />
    </AuthForm>
  </details>;
}

function CriteriaResults({ result }: { result: Eligibility }) {
  return <>
    {result.policy === 'LEGACY' && <p>This course still uses its previous lesson and assessment completion policy.</p>}
    {result.policy === 'UNCONFIGURED' && <p>No certificate eligibility policy has been configured for this course.</p>}
    <dl className="certificate-criteria">{(Object.entries(certificateCriteria) as [keyof typeof certificateCriteria, string][])
    .map(([key, label]) => {
      const { completed, total, required } = result[key];
      return <div key={key}><dt>{label}</dt><dd>{required == null ? 'Not configured'
        : total === 0 ? 'Not applicable – no matching content'
          : `${percentage(completed, total)} (${completed}/${total}); required ${required}%`}</dd></div>;
    })}</dl>
  </>;
}

function percentage(numerator: number, denominator: number) {
  return denominator ? new Intl.NumberFormat(undefined, { style: 'percent', maximumFractionDigits: 1 })
    .format(numerator / denominator) : 'Not available';
}

export function StudentLearning({ scope, course, student }: { scope: 'teacher' | 'admin'; course: string; student: string }) {
  const path = `/${scope}/courses/${course}`;
  return <>
    <PageHeading title="Student attendance and progress">
      <a className="button-outline" href={scope === 'admin' ? `/admin/students/${student}` : `${path}/students`}>Back to student records</a>
    </PageHeading>
    <Load<Learning> endpoint={`${path}/students/${student}/learning`} refreshMs={20_000}>{data => {
      const present = data.attendance.filter(item => item.status === 'PRESENT').length;
      const marked = present + data.attendance.filter(item => item.status === 'ABSENT').length;
      const completed = data.videos.filter(item => item.status === 'COMPLETED').length;
      return <>
        <p className="muted">{data.studentName}</p>
        <section className="workspace-panel">
          <h2>Live lecture attendance</h2><p>{percentage(present, marked)} · {present} of {marked} marked lectures attended</p>
          <ActivityList items={data.attendance} empty="No live lectures." />
        </section>
        <section className="workspace-panel">
          <h2>Recorded lesson completion</h2><p>{percentage(completed, data.videos.length)} · {completed} of {data.videos.length} videos completed</p>
          <ActivityList items={data.videos} empty="No published videos." />
        </section>
        <section className="workspace-panel">
          <h2>Certificate</h2><Pill>{statuses[data.eligibility.status]}</Pill><CriteriaResults result={data.eligibility} />
          {data.eligibility.status === 'ISSUED' && data.eligibility.certificateId &&
            <CertificateActions endpoint={`${path}/certificates/${data.eligibility.certificateId}/download`} />}
          <a href={`${path}/certificates`}>Manage course certificates</a>
        </section>
      </>;
    }}</Load>
  </>;
}

function ActivityList({ items, empty }: { items: Activity[]; empty: string }) {
  return items.length ? <ul>{items.map(item =>
    <li key={item.id}>{item.title} – {humanStatus(item.status)}</li>)}</ul> : <p>{empty}</p>;
}

function CertificateRow({ item, endpoint, scope }: { item: Certificate; endpoint: string; scope: 'admin' | 'teacher' | 'student' }) {
  const downloadEndpoint = `${scope === 'student' ? '/student/certificates' : endpoint}/${item.id}/download`;
  return <li>
    <header className="panel-heading"><div>
      <h3>{item.courseTitle}</h3>
      <p className="muted"><time dateTime={item.issuedAt}>{formatIndiaDate(item.issuedAt)}</time></p>
    </div><Pill tone={item.revoked ? '' : 'positive'}>{item.revoked ? 'Revoked' : 'Issued'}</Pill></header>
    {item.replacesId && <p className="muted">Replaces a revoked certificate</p>}
    {!item.revoked && <CertificateActions endpoint={downloadEndpoint} />}
    {!item.revoked && scope === 'admin' && <div className="certificate-revoke"><AuthForm label="Revoke certificate" onSubmit={async () => {
      if (!confirm('Revoke this certificate? The ID will no longer verify publicly.')) return;
      await post(`${endpoint}/${item.id}/revoke`);
      location.reload();
    }} /></div>}
  </li>;
}

export function CertificateActions({ endpoint, compact = false }: { endpoint: string; compact?: boolean }) {
  const [download, setDownload] = useState<string>();
  const [preview, setPreview] = useState<Blob>();
  return <div className="certificate-preview">
    <div className="workspace-actions">
      <AuthForm label={compact ? 'Download certificate' : 'Request certificate download'} onSubmit={async () => {
        setDownload((await get<{ url: string }>(endpoint)).url);
      }} />
      {preview ?
        <button type="button" onClick={() => setPreview(undefined)}>Close preview</button>
      : <AuthForm label={compact ? 'View' : 'Preview certificate'} onSubmit={async () => {
        const { url } = await get<{ url: string }>(endpoint);
        try {
          const response = await fetch(url, { credentials: 'omit', referrerPolicy: 'no-referrer', cache: 'no-store' });
          if (!response.ok || !navigator.pdfViewerEnabled) throw new Error();
          setPreview(new Blob([await response.arrayBuffer()], { type: 'application/pdf' }));
        } catch {
          setDownload(url);
          return 'Preview is unavailable. Use the PDF download instead.';
        }
      }} />}
      {download && <a className="button-outline" href={download} rel="noreferrer">Download certificate PDF</a>}
    </div>
    {preview && <CertificatePdfPreview pdf={preview} />}
  </div>;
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
