import { useEffect, useRef, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { IdentityLayout } from '../identity/IdentityPages';
import { ApiError, get, post, postForm } from '../identity/api';
import { certificateCriteria, humanStatus, Load, PageHeading, Paging, Pill } from './course-ui';
import { CertificateSignature, signatureImage } from './CertificateSignature';
import certificateArtwork from '../assets/certificate-preview.png';

type Certificate = { id: string; courseTitle: string; issuedAt: string; revoked: boolean; replacesId?: string | null };
type Result = { completed: number; total: number; required: number | null };
type Status = 'NOT_ELIGIBLE' | 'ELIGIBLE' | 'ISSUED' | 'REVOKED';
type Eligibility = Record<keyof typeof certificateCriteria, Result> & {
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
  const [result, setResult] = useState<Certificate>();
  return <IdentityLayout title="Verify a certificate" intro="Check the certificate ID shown on the PDF." centered>
    <img className="certificate-art" src={certificateArtwork} alt="" width={750} height={500} />
    <AuthForm label="Verify certificate" onSubmit={async (fields) => {
      setResult(undefined);
      try {
        const certificate = await get<Certificate>(`/certificates/verify?id=${encodeURIComponent(String(fields.get('id')).trim())}`);
        if (certificate.revoked) throw new ApiError(404);
        setResult(certificate);
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) {
          throw new ApiError(404, 'Certificate could not be verified. The ID is invalid or revoked.');
        }
        throw error;
      }
    }}><label>Certificate ID<input name="id" required maxLength={36} /></label></AuthForm>
    {result && <p role="status">{result.courseTitle} · Valid ·
      {' '}issued {new Date(result.issuedAt).toLocaleDateString()}</p>}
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
  return <>
    <PageHeading title="Course certificates"><a href={path}>Back to course</a></PageHeading>
    {scope === 'student' ? <Load<Eligibility> endpoint={`${endpoint}/status`} refreshMs={20_000}>
      {result => <section className="workspace-panel"><h2>Certificate eligibility</h2>
        <p><Pill>{statuses[result.status]}</Pill></p><CriteriaResults result={result} />
      </section>}
    </Load> : <CertificateRoster course={course} endpoint={endpoint} admin={scope === 'admin'} />}
    {scope !== 'teacher' && <section className="workspace-panel">
      <h2>{scope === 'admin' ? 'Issued certificates' : 'My certificates'}</h2>
      <Load<Certificate[]> endpoint={endpoint}>{(items) => !items.length ? <p>No certificates issued.</p>
        : <ul>{items.map((item) => <CertificateRow key={item.id} item={item} endpoint={endpoint} admin={scope === 'admin'} />)}</ul>}</Load>
    </section>}
  </>;
}

function CertificateRoster({ course, endpoint, admin }: { course: string; endpoint: string; admin: boolean }) {
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <section className="workspace-panel">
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
              {eligibility.issuerName} · {new Date(eligibility.issuedAt).toLocaleString()} ·{' '}
              {eligibility.issuanceMode === 'LEGACY' ? 'Legacy record' : humanStatus(eligibility.issuanceMode ?? '')}
            </p>}
              {canIssue && <IssueCertificate key={reissueOf ?? 'new'} endpoint={endpoint} studentId={id}
                name={name} override={override} reissueOf={reissueOf ?? undefined} />}
            </td></tr>;
          })}</tbody>
        </table></div> : <p>No active enrolled students.</p>}
        <Paging previous={after !== '0' ? endpoint : undefined}
          next={rows.length === 100 ? `${endpoint}?after=${rows.at(-1)!.id}` : undefined} />
      </>}
    </Load>
  </section>;
}

function IssueCertificate({ endpoint, studentId, name, override, reissueOf }: {
  endpoint: string; studentId: number; name: string; override: boolean; reissueOf?: string;
}) {
  const [drawn, setDrawn] = useState<Blob>();
  const action = reissueOf ? 'Reissue' : 'Issue';
  const label = override ? `${action} with admin override` : `${action} certificate`;
  return <details className="certificate-signature">
    <summary>{label}</summary>
    <AuthForm label={`Confirm ${label.toLowerCase()}`} onSubmit={async fields => {
      const image = signatureImage(fields, drawn);
      const condition = override ? ' despite unmet eligibility requirements' : '';
      if (!confirm(`${action} a certificate for ${name}${condition}?`)) return;
      const data = new FormData();
      data.set('certificate', new Blob([JSON.stringify({ studentId, override, reissueOf })], { type: 'application/json' }));
      data.set('signature', image, image instanceof File ? image.name : 'signature.png');
      await postForm(endpoint, data);
      location.reload();
    }}>
      {reissueOf && <p>The replacement will have a new ID. The revoked ID will remain invalid.</p>}
      <CertificateSignature onSignature={setDrawn} />
    </AuthForm>
  </details>;
}

function CriteriaResults({ result }: { result: Eligibility }) {
  return <>
    {result.policy === 'LEGACY' && <p>This course still uses its previous lesson and assessment completion policy.</p>}
    {result.policy === 'UNCONFIGURED' && <p>No certificate eligibility policy has been configured for this course.</p>}
    <dl>{(Object.entries(certificateCriteria) as [keyof typeof certificateCriteria, string][])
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
        {scope === 'admin' && <section className="workspace-panel">
          <h2>Certificate</h2><Pill>{statuses[data.eligibility.status]}</Pill><CriteriaResults result={data.eligibility} />
          <a href={`${path}/certificates`}>Manage course certificates</a>
        </section>}
      </>;
    }}</Load>
  </>;
}

function ActivityList({ items, empty }: { items: Activity[]; empty: string }) {
  return items.length ? <ul>{items.map(item =>
    <li key={item.id}>{item.title} – {humanStatus(item.status)}</li>)}</ul> : <p>{empty}</p>;
}

function CertificateRow({ item, endpoint, admin }: { item: Certificate; endpoint: string; admin: boolean }) {
  const [download, setDownload] = useState<string>();
  const [preview, setPreview] = useState<Blob>();
  const downloadEndpoint = `/student/certificates/${item.id}/download`;
  return <li>
    <p>{item.id} · {new Date(item.issuedAt).toLocaleDateString()} <Pill>{item.revoked ? 'Revoked' : 'Issued'}</Pill></p>
    {item.replacesId && <p className="muted">Replaces revoked certificate {item.replacesId}</p>}
    {!item.revoked && (admin ? <AuthForm label="Revoke certificate" onSubmit={async () => {
      if (!confirm('Revoke this certificate? The ID will no longer verify publicly.')) return;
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
