import studyArtwork from '../assets/study-progress.png';
import { Load } from './course-ui';

type CourseProgress = {
  lessons: number;
  completed: number;
  quizzes: number;
  quizzesSubmitted: number;
  present: number;
  absent: number;
};

export function ProgressBar({ label, count, total, status }: {
  label: string; count: number; total: number; status?: string;
}) {
  return <div className="progress-bar">
    <div><strong>{label}</strong><span>{count} / {total} {status}</span></div>
    <meter aria-label={label} min={0} max={Math.max(1, total)} value={count} />
  </div>;
}

export function CourseProgressCharts({ course, courseTitle, refreshMs }: {
  course: string; courseTitle?: string; refreshMs?: number;
}) {
  return <Load<CourseProgress> endpoint={`/student/courses/${course}/progress`} refreshMs={refreshMs}>{(data) => {
    const marked = data.present + data.absent;
    return <section className="workspace-panel progress-section">
      <header className="progress-heading">
        <div><h2>My course progress</h2>{courseTitle && <p>{courseTitle}</p>}</div>
        <img src={studyArtwork} alt="" width={720} height={480} loading="lazy" />
      </header>
      <div className="progress-grid">
        {data.lessons ? <ProgressBar label="Lesson progress" count={data.completed} total={data.lessons} status="completed" />
          : <p>No published lessons yet.</p>}
        {data.quizzes ? <ProgressBar label="Quiz progress" count={data.quizzesSubmitted} total={data.quizzes} status="submitted" />
          : <p>No published quizzes yet.</p>}
        {marked ? <ProgressBar label="Attendance" count={data.present} total={marked} status="marked present" />
          : <p>No attendance marks published yet.</p>}
      </div>
    </section>;
  }}</Load>;
}
