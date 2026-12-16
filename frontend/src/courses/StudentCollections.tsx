import { useState } from 'react';
import { formatIndiaDate } from '../india-time';
import { CertificateActions } from './AcademicPages';
import type { Eligibility } from './AcademicPages';
import { Cover, Load, PageHeading, Paging, Pill } from './course-ui';
import type { Course } from './course-ui';
import { OverviewBand, percent } from './DashboardVisuals';
import { useOverviewData } from './useOverviewData';
import courseArtwork from '../assets/study-books.png';
import trophy from '../assets/certificate-trophy.png';
import medal from '../assets/certificate-medal.png';
import { ArrowRight, BookOpen, ChartNoAxesColumn, Check, CircleDashed, Ellipsis, Layers, LockKeyholeOpen,
  Play, Search, UserRound, Award, Crown } from 'lucide-react';

type Progress = { lessons: number; completed: number };
type Kind = 'courses' | 'certificates';
type State = 'All' | 'Completed' | 'In progress' | 'Not started' | 'Earned' | 'Eligible' | 'Revoked' | 'Not ready' | 'Unavailable' | 'Loading';
const studyStates: State[] = ['All', 'In progress', 'Completed', 'Not started'];
const certificateStates: State[] = ['All', 'Earned', 'Eligible', 'In progress', 'Not ready', 'Revoked'];
const coursePath = (id: number) => `/student/courses/${id}`;
const progressEndpoint = (id: number) => `${coursePath(id)}/progress`;
const certificateEndpoint = (id: number) => `${coursePath(id)}/certificates/status`;

export function StudentCollection({ kind, name }: { kind: Kind; name: string }) {
  const certificates = kind === 'certificates';
  const path = `/student/${kind}`;
  const params = new URLSearchParams(location.search);
  const query = (params.get('q') ?? '').slice(0, 160);
  const before = params.get('before') ?? '0';
  const search = (values: Record<string, string>) => path + '?' + new URLSearchParams({ q: query, ...values });
  return <>
    <PageHeading eyebrow={`Welcome back, ${name.split(/\s+/)[0]}`}
      title={certificates ? 'My certificates' : 'My courses'}
      description={certificates ? 'Your learning achievements, skills, and milestones — all in one place.'
        : 'Continue learning, track your progress, and achieve your goals.'}>
      {!certificates && <a className="workspace-button" href="/student/explore"><Layers size={19} /> Browse courses <ArrowRight size={18} /></a>}
    </PageHeading>
    <Load<Course[]> endpoint={`/student/courses?${new URLSearchParams({ q: query, before })}`}>
      {courses => <>
        <CollectionGrid courses={courses} kind={kind} path={path} query={query}
          paged={before !== '0' || courses.length === 24 || !!query} />
        <Paging previous={before !== '0' ? search({}) : undefined}
          next={courses.length === 24 ? search({ before: String(courses.at(-1)!.id) }) : undefined} />
        {certificates && !!courses.length && <aside className="achievement-strip">
          <Crown aria-hidden="true" /><div><strong>Your learning achievements</strong>
            <p>Keep learning and track the requirements for your next certificate.</p></div>
          <a className="workspace-button" href="/student/courses"><BookOpen size={16} /> Continue learning</a>
        </aside>}
      </>}
    </Load>
  </>;
}

function studyState(progress: Progress): State {
  if (progress.lessons > 0 && progress.completed >= progress.lessons) return 'Completed';
  return progress.completed ? 'In progress' : 'Not started';
}

function certificateState(eligibility: Eligibility): State {
  if (eligibility.status === 'ISSUED') return 'Earned';
  if (eligibility.status === 'REVOKED') return 'Revoked';
  if (eligibility.status === 'ELIGIBLE') return 'Eligible';
  const criteria = [eligibility.assignments, eligibility.quizzes, eligibility.videos, eligibility.liveAttendance];
  return criteria.some(criterion => criterion.required != null && criterion.completed > 0) ? 'In progress' : 'Not ready';
}

function CollectionGrid({ courses, kind, path, query, paged }: {
  courses: Course[]; kind: Kind; path: string; query: string; paged: boolean;
}) {
  const certificates = kind === 'certificates';
  const endpoint = certificates ? certificateEndpoint : progressEndpoint;
  const { data, retry } = useOverviewData<Progress | Eligibility>(courses.map(course => endpoint(course.id)));
  const [filter, setFilter] = useState<State>('All');
  const [category, setCategory] = useState('');
  const [sort, setSort] = useState('recent');
  const [text, setText] = useState(query);
  const categories = [...new Set(courses.map(course => course.category))].sort((a, b) => a.localeCompare(b));
  const rows = courses.map(course => {
    const item = data?.[endpoint(course.id)];
    const eligibility = item && 'status' in item ? item : undefined;
    const progress = item && 'lessons' in item ? item : undefined;
    const state = eligibility ? certificateState(eligibility)
      : progress ? studyState(progress) : data ? 'Unavailable' : 'Loading';
    return { course, eligibility, progress, state };
  });
  const count = (state: State) => state === 'All' ? rows.length : rows.filter(row => row.state === state).length;
  const loaded = !!data && rows.every(row => row.state !== 'Unavailable');
  const completedLessons = rows.reduce((sum, row) => sum + (row.progress?.completed ?? 0), 0);
  const lessons = rows.reduce((sum, row) => sum + (row.progress?.lessons ?? 0), 0);
  const needle = text.trim().toLocaleLowerCase();
  const shown = rows.filter(({ course, state }) => (filter === 'All' || state === filter)
    && (!category || course.category === category)
    && (!needle || `${course.title} ${course.code} ${course.category}`.toLocaleLowerCase().includes(needle)));
  if (sort === 'name') shown.sort((a, b) => a.course.title.localeCompare(b.course.title));
  if (sort === 'progress') shown.sort((a, b) => {
    if (certificates) return Date.parse(b.eligibility?.issuedAt ?? '1970-01-01') - Date.parse(a.eligibility?.issuedAt ?? '1970-01-01');
    const rate = (progress?: Progress) => progress ? progress.completed / Math.max(1, progress.lessons) : -1;
    return rate(b.progress) - rate(a.progress);
  });
  const states = certificates ? certificateStates : studyStates;
  const metrics = certificates ? [
    { icon: Layers, label: 'Certificates earned', value: loaded ? count('Earned') : null },
    { icon: CircleDashed, label: 'In progress', value: loaded ? count('In progress') : null },
    { icon: LockKeyholeOpen, label: 'Eligible to earn', value: loaded ? count('Eligible') : null },
  ] : [
    { icon: Layers, label: 'Enrolled courses', value: courses.length },
    { icon: Play, label: 'In progress', value: loaded ? count('In progress') : null },
    { icon: Check, label: 'Completed', value: loaded ? count('Completed') : null },
    { icon: ChartNoAxesColumn, label: 'Lesson progress', value: loaded ? percent(completedLessons, lessons) : null },
  ];
  return <>
    <OverviewBand title={(certificates ? 'Celebrate Your Learning Journey!' : 'Your learning progress') + (paged ? ' · this page' : '')}
      description={certificates ? 'Earn, collect, and showcase certificates as you build real-world skills.'
        : 'A quick look at your activity across your courses.'}
      metrics={metrics} tone={certificates ? 'accent' : 'light'} artwork={certificates ? trophy : courseArtwork} />
    <div className="collection-toolbar">
      <div className="segmented-control" role="group" aria-label={certificates ? 'Certificate status' : 'Course progress status'}>
        {states.filter(state => state !== 'Revoked' || count(state) > 0).map(state => <button key={state} type="button" aria-pressed={state === filter}
          onClick={() => setFilter(state)}>{state === 'All' ? (certificates ? 'All certificates' : 'All courses') : state}
          {(state === 'All' || loaded) && ` (${count(state)})`}</button>)}
      </div>
      <form action={path} className="collection-search" role="search">
        <input type="search" name="q" aria-label={certificates ? 'Search certificates' : 'Search in my courses'}
          placeholder={certificates ? 'Search certificates…' : 'Search in my courses…'}
          maxLength={160} value={text} onChange={event => setText(event.target.value)} />
        <button type="submit" aria-label="Search"><Search size={17} /></button>
        {query && <a href={path}>Clear search</a>}
      </form>
      <select aria-label="Category" value={category} onChange={event => setCategory(event.target.value)}>
        <option value="">Category</option>
        {categories.map(item => <option key={item}>{item}</option>)}
      </select>
      <select aria-label="Sort courses" value={sort} onChange={event => setSort(event.target.value)}>
        <option value="recent">Sort: Recent</option><option value="name">Sort: Course name</option>
        <option value="progress">{certificates ? 'Sort: Recently issued' : 'Sort: Highest progress'}</option>
      </select>
    </div>
    {data && !loaded && <p className="collection-status" role="status">Some course information could not be loaded.{' '}
      <button type="button" className="button-outline" onClick={retry}>Retry</button></p>}
    {shown.length ? <div className={`course-grid collection-grid${certificates ? ' certificate-collection' : ''}`}>
      {shown.map(({ course, progress, eligibility, state }) => {
        const href = coursePath(course.id);
        return <article className="course-card collection-card" key={course.id}>
          <div className="collection-cover"><Cover course={course} role="STUDENT" />
            <Pill tone={state === 'Completed' || state === 'Earned' ? 'positive' : state === 'In progress' ? 'pending' : ''}>
              {(state === 'Completed' || state === 'Earned') && <Check size={14} />}
              {state === 'Loading' ? 'Loading…' : state}
            </Pill></div>
          <div className="collection-card-body">
            <div className="collection-card-heading"><span className="course-code">{course.code}</span>
              <h2><a href={certificates ? `${href}/certificates` : href}>{course.title}</a></h2>
              {state === 'Earned' && <img className="certificate-medal" alt="" src={medal} />}</div>
            <p className="course-metadata">
              {course.teacherNames && <span><UserRound size={15} />{course.teacherNames}</span>}
              <span><Layers size={15} />{course.category}</span>
            </p>
            {progress && progress.lessons > 0 && <div className="collection-progress">
              <meter aria-label={`Lesson progress for ${course.title}`} min={0} max={progress.lessons} value={progress.completed} />
              <strong>{percent(progress.completed, progress.lessons)}</strong>
            </div>}
            {progress && !progress.lessons && <p className="muted">No published lessons yet.</p>}
            {certificates && eligibility && <CertificateProgress eligibility={eligibility} />}
            {certificates && <p className="certificate-card-status"><Award size={22} />
              {state === 'Earned' && eligibility?.issuedAt ? `Issued ${formatIndiaDate(eligibility.issuedAt)}`
                : state === 'Eligible' ? 'Requirements met · awaiting issuance'
                  : state === 'Loading' ? 'Checking eligibility…' : 'View certificate requirements'}
            </p>}
            <div className="workspace-actions collection-card-actions">
              {certificates && state === 'Earned' && eligibility?.certificateId
                ? <CertificateActions compact endpoint={`/student/certificates/${eligibility.certificateId}/download`} />
                : <a className="workspace-button" href={certificates ? `${href}/certificates` : `${href}#lesson-playlist-heading`}>
                  {certificates ? <Award size={16} /> : <Play size={16} />}
                  {certificates ? 'View certificate status' : state === 'Completed' ? 'Review course' : 'Continue'}
                </a>}
              {state !== 'Earned' && <a className="button-outline" href={href}><BookOpen size={16} /> Course details</a>}
              <details className="collection-more">
                <summary aria-label={`More options for ${course.title}`}><Ellipsis size={18} /></summary>
                <nav aria-label={`Course links for ${course.title}`}>
                  <a href={href}>Course overview</a>
                  <a href={`${href}/certificates`}>Certificate requirements</a>
                  <a href={`${href}/assessments`}>Assessments</a>
                  <a href={`${href}/live?view=attendance`}>Attendance</a>
                </nav>
              </details>
            </div>
          </div>
        </article>;
      })}
    </div> : <section className="workspace-panel empty-panel">
      <h2>{!data && filter !== 'All' ? 'Loading course information…'
        : courses.length || query ? 'No matches for these filters' : 'You haven’t enrolled in a course yet'}</h2>
      {courses.length || query ? <button type="button" className="button-outline" onClick={() => {
        if (query) location.assign(path);
        else { setFilter('All'); setText(''); setCategory(''); }
      }}>Clear filters</button> : <a className="workspace-button" href="/student/explore">Browse available courses</a>}
    </section>}
  </>;
}

function CertificateProgress({ eligibility }: { eligibility: Eligibility }) {
  const required = [eligibility.assignments, eligibility.quizzes, eligibility.videos, eligibility.liveAttendance]
    .filter(item => item.required != null && item.required > 0 && item.total > 0);
  if (!required.length) return null;
  const met = required.filter(item => item.completed * 100 >= item.total * item.required!).length;
  return <div className="collection-progress">
    <meter aria-label="Certificate criteria met" min={0} max={required.length} value={met} />
    <strong>{met}/{required.length} criteria</strong>
  </div>;
}
