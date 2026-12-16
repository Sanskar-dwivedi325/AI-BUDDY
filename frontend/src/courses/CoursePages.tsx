import { formatIndiaDate } from '../india-time';
import { useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { post, postForm, put, putForm, remove } from '../identity/api';
import type { Profile, Role } from '../identity/api';
import { certificateCriteria, Cover, CourseCards, courseHref, humanStatus, Load, PageHeading, Paging, Pill } from './course-ui';
import type { Course, Criteria, Person } from './course-ui';
import { LessonList, LessonRoute, StudentCourseViewer, TeacherVideos } from './LessonPages';
import { AttendancePage, CourseLive, LectureRecordings, LiveCourses } from './LivePages';
import { Assessments, QuizEditor, StudentAttempt, StudentQuiz } from './AssessmentPages';
import { Certificates, Gradebook, StudentLearning } from './AcademicPages';
import { SavedSignatureSettings } from './CertificateSignature';
import { CommunityCourses, CourseAssistant, CourseForum, CourseMessages } from './CommunityPages';
import logo from '../assets/ai-buddy-logo-transparent.png';
import { AdminReports, CourseAnalytics, CoursePeople, CoursePerson } from './AnalyticsPages';
import { AccountStatusFilter, ManageAccount, TeacherAssignments, accountStatus } from './AdminAccounts';
import { TeacherSupport } from './TeacherSupport';
import { PopularCourses } from './CourseCarousel';
import { ThemeToggle } from '../ThemeToggle';
import { IdentityLayout } from '../identity/IdentityPages';
import { StudentCollection } from './StudentCollections';

const params = new URLSearchParams(location.search);
const search = (params.get('q') ?? '').slice(0, 160);
const before = params.get('before') ?? '0';
const after = params.get('after') ?? '0';

type Assignment = { id: number; name: string; status: string; assigned: boolean };
type Enrollment = { courseId: number; courseTitle: string; studentId: number; studentName: string; enrolledAt: string; status: string };

function query(path: string, values: Record<string, string>) {
  return path + '?' + new URLSearchParams(values).toString();
}

function List({ endpoint, path, title, profile, pickCourse, pickCertificate }: {
  endpoint: string; path: string; title: string; profile?: Profile; pickCourse?: boolean; pickCertificate?: boolean;
}) {
  const role = path === '/student/explore' ? undefined : profile?.role;
  const archiveView = path === '/admin/courses';
  const archived = archiveView && params.get('archived') === 'true';
  const filters = { q: search, ...(archiveView ? { archived: String(archived) } : {}) };
  const signatureScope = pickCertificate && (role === 'ADMIN' || role === 'TEACHER')
    ? role === 'ADMIN' ? 'admin' : 'teacher' : undefined;
  return <>
    <PageHeading title={title} description={pickCertificate ? 'Choose a course to review eligibility or view issued certificates.'
      : pickCourse ? 'Choose a course to manage teacher assignments.' : undefined}>
      {path === '/admin/courses' && <a className="workspace-button" href="/admin/courses/new">Create course</a>}
      {path === '/student/courses' && <a className="button-outline" href="/student/explore">Browse courses</a>}
      {path === '/student/explore' && <a className="button-outline" href="/student/courses">My courses</a>}
      {signatureScope && <a className="button-outline" href="#saved-signature">Manage saved signature</a>}
    </PageHeading>
    {archiveView && <nav className="workspace-actions" aria-label="Course status">
      <a className="button-outline" aria-current={!archived ? 'page' : undefined} href={path}>Active courses</a>
      <a className="button-outline" aria-current={archived ? 'page' : undefined}
        href={query(path, { archived: 'true' })}>Archived courses</a>
    </nav>}
    <form action={path} className="catalog-filter" role="search">
      {archived && <input type="hidden" name="archived" value="true" />}
      <label>Filter courses<input type="search" name="q" defaultValue={search} maxLength={160} /></label>
      <button type="submit">Filter</button>
      {search && <a href={archived ? query(path, { archived: 'true' }) : path}>Clear</a>}
    </form>
    <Load<Course[]> endpoint={query(endpoint, { ...filters, before })}>{(courses) => <>
      {!courses.length ? <section className="workspace-panel empty-panel">
        <h2>{search ? 'No courses match your search' : path === '/student/courses'
          ? 'You haven’t enrolled in a course yet' : 'No courses to show'}</h2>
        {search ? <a href={archived ? query(path, { archived: 'true' }) : path}>Clear filters</a>
          : path === '/student/courses' ? <a href="/student/explore">Browse available courses</a>
          : path === '/teacher/courses' ? <p>Courses appear here after an administrator assigns them to you.</p>
          : null}
      </section> : pickCertificate
        ? <section className="workspace-panel table-scroll">
          <h2>Courses</h2>
          <table className="workspace-table">
            <thead><tr><th scope="col">Course</th><th scope="col">Status</th><th scope="col">Certificates</th></tr></thead>
            <tbody>{courses.map(course => <tr key={course.id}>
              <th scope="row">{course.title} <span className="muted">· {course.code}</span></th>
              <td><Pill>{humanStatus(course.status)}</Pill></td>
              <td><a className="button-outline" href={`${courseHref(course, role)}/certificates`}>View certificates
                <span className="visually-hidden"> for {course.title}</span></a></td>
            </tr>)}</tbody>
          </table>
        </section> : role === 'ADMIN' && !pickCourse
        ? <div className="workspace-panel table-scroll"><table className="workspace-table">
          <thead><tr><th scope="col">Code</th><th scope="col">Course</th><th scope="col">Category</th>
            <th scope="col">Enrolled</th><th scope="col">Status</th></tr></thead>
          <tbody>{courses.map((course) => <tr className="clickable-course-row" key={course.id}>
            <td>{course.code}</td><td><a className="stretched-course-link" href={courseHref(course, role)}>{course.title}</a></td>
            <td>{course.category}</td><td>{course.enrolledCount}</td><td><Pill>{humanStatus(course.status)}</Pill></td>
          </tr>)}</tbody>
        </table></div>
        : <CourseCards courses={courses} role={role}
            link={pickCourse ? (course) => `/admin/courses/${course.id}/teachers` : undefined}
            action={role === 'TEACHER' ? course => <a className="course-card-action" href={`/teacher/courses/${course.id}/live?view=attendance`}>Attendance</a> : undefined} />}
      <Paging previous={before !== '0' ? query(path, filters) : undefined}
        next={courses.length === 24 ? query(path, { ...filters, before: String(courses.at(-1)!.id) }) : undefined} />
    </>}</Load>
    {signatureScope && <SavedSignatureSettings scope={signatureScope} />}
  </>;
}

export function PublicCourses({ path }: { path: string }) {
  if (path === '/') return <IdentityLayout title="Popular courses" catalog><PopularCourses /></IdentityLayout>;
  const id = /^\/courses\/(\d+)$/.exec(path)?.[1];
  return <div className="public-courses">
    <header className="identity-header">
      <a href="/"><img src={logo} alt="AI Buddy" /></a>
      <nav className="workspace-actions" aria-label="Public navigation">
        <a href="/courses">Courses</a><a href="/certificates/verify">Verify certificate</a>
        <a className="button-outline" href="/login">Sign in</a><ThemeToggle />
      </nav>
    </header>
    <main className="workspace-main workspace-inner-page">
      {id ? <Load<Course> endpoint={`/courses/${id}`}>{(course) => <Detail course={course} />}</Load>
        : <List path="/courses" endpoint="/courses" title="Find your next course" />}
    </main>
  </div>;
}

export function CourseRoute({ path, profile }: { path: string; profile: Profile }) {
  const { role } = profile;
  const base = `/${role.toLowerCase()}/courses`;
  if (role === 'STUDENT' && (path === base || path === '/student/certificates')) {
    return <StudentCollection kind={path === base ? 'courses' : 'certificates'} name={profile.name} />;
  }
  if (path === '/student/teachers') return <CoursePeople scope="student" />;
  if (path === '/teacher/students') return <CoursePeople scope="teacher" />;
  const person = /^\/(student|teacher)\/people\/(\d+)$/.exec(path);
  if (person && person[1] === role.toLowerCase() && role !== 'ADMIN') {
    return <CoursePerson scope={role === 'STUDENT' ? 'student' : 'teacher'} id={person[2]} />;
  }
  if (path === '/admin/reports' && role === 'ADMIN') return <AdminReports />;
  if (path === '/teacher/support' || path === '/admin/support') return <TeacherSupport admin={role === 'ADMIN'} />;
  const analysis = /^\/(teacher|admin)\/courses\/(\d+)\/analytics$/.exec(path);
  if (analysis && role !== 'STUDENT') return <CourseAnalytics scope={role === 'ADMIN' ? 'admin' : 'teacher'} course={analysis[2]} />;
  const coursePicker = /^\/(student|teacher)\/(messages|discussions|assistant)$/.exec(path);
  if (coursePicker && (coursePicker[2] !== 'assistant' || role === 'STUDENT')) {
    return <CommunityCourses scope={role === 'TEACHER' ? 'teacher' : 'student'}
      page={coursePicker[2] as 'messages' | 'discussions' | 'assistant'} />;
  }
  const forum = /^\/(student|teacher)\/courses\/(\d+)\/discussions(?:\/(\d+))?$/.exec(path);
  if (forum) return <CourseForum scope={role === 'TEACHER' ? 'teacher' : 'student'} course={forum[2]} thread={forum[3]} />;
  const messages = /^\/(student|teacher)\/courses\/(\d+)\/messages$/.exec(path);
  if (messages) return <CourseMessages scope={role === 'TEACHER' ? 'teacher' : 'student'} course={messages[2]} />;
  const assistant = /^\/student\/courses\/(\d+)\/assistant$/.exec(path);
  if (assistant) return <CourseAssistant course={assistant[1]} />;
  const gradebook = /^\/(teacher|admin)\/courses\/(\d+)\/gradebook$/.exec(path);
  if (gradebook) return <Gradebook course={gradebook[2]} scope={role === 'ADMIN' ? 'admin' : 'teacher'} />;
  if (path === `/${role.toLowerCase()}/certificates`) {
    return <List endpoint={base} path={path} title={role === 'STUDENT' ? 'My certificates' : 'Course certificates'}
      profile={profile} pickCertificate />;
  }
  const certificates = /^\/(student|teacher|admin)\/courses\/(\d+)\/certificates$/.exec(path);
  if (certificates) return <Certificates scope={role === 'ADMIN' ? 'admin' : role === 'TEACHER' ? 'teacher' : 'student'} course={certificates[2]} />;
  const assessment = /^\/(student|teacher|admin)\/courses\/(\d+)\/assessments$/.exec(path);
  if (assessment) return <Assessments course={assessment[2]} scope={role.toLowerCase() as 'student' | 'teacher' | 'admin'} />;
  const quiz = /^\/(teacher|admin)\/courses\/(\d+)\/quizzes\/(\d+|new)$/.exec(path);
  if (quiz) return <QuizEditor course={quiz[2]} id={quiz[3]} scope={role === 'ADMIN' ? 'admin' : 'teacher'} />;
  const studentQuiz = /^\/student\/courses\/(\d+)\/quizzes\/(\d+)$/.exec(path);
  if (studentQuiz) return <StudentQuiz course={studentQuiz[1]} id={studentQuiz[2]} />;
  const attempt = /^\/student\/courses\/(\d+)\/attempts\/(\d+)$/.exec(path);
  if (attempt) return <StudentAttempt course={attempt[1]} id={attempt[2]} />;
  const scope = role === 'TEACHER' ? 'teacher' : role === 'STUDENT' ? 'student' : 'admin';
  const recordings = /^\/(teacher|student|admin)\/courses\/(\d+)\/live\/(\d+)\/recordings$/.exec(path);
  if (recordings) return <LectureRecordings course={recordings[2]} lecture={recordings[3]} scope={scope} />;
  if (path === `/${scope}/live` || path === `/${scope}/attendance`) {
    return <LiveCourses scope={scope} attendance={path.endsWith('/attendance')} />;
  }
  const lecture = /^\/(teacher|admin)\/courses\/(\d+)\/live\/(\d+)$/.exec(path);
  if (lecture) return <CourseLive scope={scope} course={lecture[2]} lecture={lecture[3]} />;
  const live = /^\/(teacher|student|admin)\/courses\/(\d+)\/live(?:\/(\d+)\/attendance(?:\/imports\/(\d+))?)?$/.exec(path);
  if (live) return live[3] ? <AttendancePage scope={scope} course={live[2]} lecture={live[3]} importId={live[4]} />
    : <CourseLive scope={scope} course={live[2]} />;
  if (path === '/teacher/videos' && role === 'TEACHER') return <TeacherVideos />;
  const lesson = /^\/(teacher|student|admin)\/courses\/(\d+)\/lessons\/(\d+|new)$/.exec(path);
  if (lesson && (lesson[3] !== 'new' || role !== 'STUDENT')) {
    return <LessonRoute course={lesson[2]} id={lesson[3]} scope={scope} />;
  }
  if (path === base) return <List endpoint={base} path={base}
    title={role === 'ADMIN' ? 'Courses' : role === 'TEACHER' ? 'Assigned courses' : 'My courses'} profile={profile} />;
  if (path === '/student/explore') return <List endpoint="/courses" path={path} title="Browse courses" profile={profile} />;
  if (path === '/admin/courses/new') return <CourseForm />;
  if (path === '/admin/teachers/assign-courses') {
    return <List endpoint="/admin/courses" path={path} title="Assign courses" profile={profile} pickCourse />;
  }
  if (path === '/admin/students') return <Students />;
  if (path === '/admin/enrollments') return <Load<Enrollment[]> endpoint={path}>{(items) => <>
    <PageHeading title="Enrollments" description="Review the 50 most recent course enrollments." />
    <EnrollmentTable items={items} />
  </>}</Load>;
  const courseEnrollments = /^\/admin\/courses\/(\d+)\/enrollments$/.exec(path);
  if (courseEnrollments) return <Load<Enrollment[]> endpoint={path}>{items => <>
    <PageHeading title="Course enrollments" description="Review the 50 most recent enrollments for this course.">
      <a className="button-outline" href={`/admin/courses/${courseEnrollments[1]}`}>Back to course</a>
    </PageHeading>
    <EnrollmentTable items={items} />
  </>}</Load>;

  const success = /^\/student\/enrollment\/(\d+)\/success$/.exec(path)?.[1];
  if (success) return <Load<Course> endpoint={`/student/courses/${success}`}>{(course) => <>
    <PageHeading title="You are enrolled" description={course.title} />
    <section className="workspace-panel">
      <p>Your course is now available in My courses.</p>
      <a className="workspace-button" href={courseHref(course, 'STUDENT')}>Open course</a>
    </section>
  </>}</Load>;

  const studentId = /^\/admin\/students\/(\d+)$/.exec(path)?.[1];
  if (studentId) return <Load<{ profile: Person; enrollments: Enrollment[] }> endpoint={path}>
    {({ profile: person, enrollments }) => <>
      <PageHeading title={person.name} description={person.email ?? undefined} />
      <ManageAccount person={person} directory="/admin/students" />
      <h2>Course enrollments</h2><p className="muted">{person.courseCount} active course enrollments</p>
      <EnrollmentTable items={enrollments} showLearning />
    </>}
  </Load>;
  if (/^\/admin\/teachers\/\d+$/.test(path)) return <Load<Person> endpoint={path}>{(person) => <>
    <PageHeading title={person.name} description={person.email ?? undefined}>
      <a className="button-outline" href="#course-assignments">Manage course assignments</a>
    </PageHeading>
    <ManageAccount person={person} directory="/admin/teachers" />
    <TeacherAssignments id={person.id} count={person.courseCount} />
  </>}</Load>;

  const learning = /^\/(teacher|admin)\/courses\/(\d+)\/students\/(\d+)\/learning$/.exec(path);
  if (learning && scope !== 'student') return <StudentLearning scope={scope} course={learning[2]} student={learning[3]} />;
  const match = /^\/(?:student|teacher|admin)\/courses\/(\d+)(?:\/(edit|teachers|students|enroll))?$/.exec(path);
  if (!match) return <PageHeading title="Page not available" />;
  const [, id, action] = match;
  if (role === 'STUDENT' && action === 'enroll') {
    return <Load<Course> endpoint={`/courses/${id}`}>{(course) => <EnrollmentConfirm course={course} />}</Load>;
  }
  return <Load<Course> endpoint={`${base}/${id}`}>{(course) => {
    if (role === 'ADMIN' && action === 'edit') return <CourseForm course={course} />;
    if (role === 'ADMIN' && action === 'teachers') return <Assignments course={course} />;
    if (role === 'TEACHER' && action === 'students') return <Roster course={course} />;
    return <Detail course={course} role={role} />;
  }}</Load>;
}

function Detail({ course, role }: { course: Course; role?: Role }) {
  const displayEnrollment = !role;
  return <>
    <PageHeading title={course.title} description={`${course.code} · ${course.category}`}>
      {role === 'ADMIN' && course.status !== 'ARCHIVED' && <>
        <a className="workspace-button" href={`/admin/courses/${course.id}/edit`}>Edit course</a>
        <a className="button-outline" href={`/admin/courses/${course.id}/teachers`}>Assign teachers</a>
      </>}
      {role === 'TEACHER' && <a className="workspace-button" href={`/teacher/courses/${course.id}/students`}>View students</a>}
      {(role === 'TEACHER' || role === 'ADMIN') && course.status === 'PUBLISHED' && <a className="button-outline"
        href={`/${role.toLowerCase()}/courses/${course.id}/analytics`}>Course analysis</a>}
      {role && <a className="button-outline"
        href={`/${role.toLowerCase()}/courses/${course.id}/certificates`}>Certificates</a>}
      {role && course.hasCurriculum && <a className="button-outline"
        href={`/api/v1/${role.toLowerCase()}/courses/${course.id}/curriculum`}>Download curriculum (PDF)</a>}
      {!role && course.enrolled && <a className="workspace-button" href={courseHref(course, 'STUDENT')}>Open course</a>}
      {!role && !course.enrolled && course.enrollmentOpen && <a className="workspace-button" href={`/student/courses/${course.id}/enroll`}>Enroll now</a>}
    </PageHeading>
    {role && <CourseTasks course={course} role={role} />}
    {(role === 'STUDENT' || role === 'TEACHER') && <nav className="workspace-actions" aria-label="Course community">
      <a href={`/${role.toLowerCase()}/courses/${course.id}/discussions`}>Discussions</a>
      <a href={`/${role.toLowerCase()}/courses/${course.id}/messages`}>Messages</a>
      {role === 'STUDENT' && <a href={`/student/courses/${course.id}/assistant`}>AI study assistant</a>}
    </nav>}
    {role === 'STUDENT' ? <StudentCourseViewer course={course} /> : <div className="dashboard-grid course-detail">
      <section className="workspace-panel">
        <h2>Course overview</h2><p className="course-description">{course.description}</p>
        {role ? <LessonList course={course.id} scope={role === 'ADMIN' ? 'admin' : 'teacher'}
          readOnly={course.status === 'ARCHIVED'} />
          : <><h2>Course curriculum</h2><p>Published lesson content is available to enrolled students.</p></>}
        {role === 'ADMIN' && <div className="workspace-actions">
          {course.status !== 'ARCHIVED' && <AuthForm label="Archive course" onSubmit={async () => {
            if (!confirm('Archive this course and remove it from the catalog and workspaces?')) return;
            await post(`/admin/courses/${course.id}/archive`);
            location.assign('/admin/courses?archived=true');
          }} />}
          {course.status === 'ARCHIVED' && <AuthForm label="Restore course" onSubmit={async () => {
            if (!confirm('Restore this course and its previous availability?')) return;
            await post(`/admin/courses/${course.id}/restore`);
            location.reload();
          }} />}
          <AuthForm label="Delete course permanently" onSubmit={async () => {
            if (!confirm('Permanently remove this course from the LMS? Historical student records will be kept.')) return;
            await remove(`/admin/courses/${course.id}`);
            location.assign('/admin/courses');
          }} />
        </div>}
      </section>
      <section className="workspace-panel detail-sidebar">
        <Cover course={course} role={role} />
        {displayEnrollment
          ? <Pill tone={course.enrolled ? 'positive' : ''}>{course.enrolled ? 'Enrolled'
            : course.enrollmentOpen ? 'Free enrollment' : 'Enrollment closed'}</Pill>
          : <><Pill>{humanStatus(course.status)}</Pill><p>{course.enrolledCount ?? 0} enrolled students</p>
            <p>{course.enrollmentOpen ? 'Free enrollment open' : 'Enrollment closed'}</p></>}
      </section>
    </div>}
  </>;
}

function CourseTasks({ course, role }: { course: Course; role: Role }) {
  const base = courseHref(course, role);
  const tasks = [['Live lectures', '/live?view=videos'], ['Live schedule', '/live'],
    ['Attendance', '/live?view=attendance'], ['Assignments', '/assessments#assignments'], ['Quizzes', '/assessments#quizzes']];
  if (role !== 'STUDENT') tasks.push(['Gradebook', '/gradebook']);
  if (role === 'TEACHER') tasks.push(['Add video lesson', '/lessons/new']);
  if (role === 'ADMIN') tasks.push(['Enrollments', '/enrollments']);
  if (role === 'STUDENT') tasks.push(['Progress', '/assessments']);
  return <nav className="course-task-grid" aria-label="Course tasks">
    {tasks.map(([label, path]) => <a className="workspace-panel course-task" key={label} href={base + path}>
      {label}<span aria-hidden="true">→</span>
    </a>)}
  </nav>;
}

function EnrollmentConfirm({ course }: { course: Course }) {
  const target = courseHref(course, 'STUDENT');
  return <>
    <PageHeading title="Enroll in course" description={`${course.code} · ${course.title}`} />
    <section className="workspace-panel edit-panel">
      {course.enrolled ? <><p>You are already enrolled.</p><a href={target}>Open course</a></>
        : !course.enrollmentOpen ? <p>Enrollment is closed for this course.</p>
          : <AuthForm label="Confirm enrollment" onSubmit={async () => {
            await post(`/student/courses/${course.id}/enroll`);
            location.assign(`/student/enrollment/${course.id}/success`);
          }}><p>Enrollment is free. You’ll find this course in My courses after enrolling.</p></AuthForm>}
      <a href={courseHref(course)}>Back to course details</a>
    </section>
  </>;
}

function CourseForm({ course }: { course?: Course }) {
  const [configureCriteria, setConfigureCriteria] = useState(!course || !!course.certificateCriteria);
  if (course?.status === 'ARCHIVED') return <PageHeading title="Archived courses cannot be edited" />;
  return <>
    <PageHeading title={course ? 'Edit course' : 'Create course'} description={course?.title} />
    <section className="workspace-panel edit-panel">
      <AuthForm label={course ? 'Save changes' : 'Create course'} onSubmit={async (fields) => {
        const input = { code: fields.get('code'), title: fields.get('title'), description: fields.get('description'),
          category: fields.get('category'), cover: fields.get('cover'), status: fields.get('status'),
          enrollmentOpen: fields.has('enrollmentOpen'), certificateCriteria: configureCriteria ? Object.fromEntries(
            Object.keys(certificateCriteria).map(key => [key, fields.has(key + 'Enabled') ? Number(fields.get(key)) : null])) : undefined };
        const thumbnail = fields.get('thumbnail');
        const hasThumbnail = thumbnail instanceof File && thumbnail.size > 0;
        const removeThumbnail = fields.has('removeThumbnail');
        const curriculum = fields.get('curriculum');
        const hasCurriculum = curriculum instanceof File && curriculum.size > 0;
        const removeCurriculum = fields.has('removeCurriculum');
        const endpoint = course ? `/admin/courses/${course.id}` : '/admin/courses';
        const payload = course ? { course: input, version: course.version } : input;
        let saved: Course;
        if (hasThumbnail || removeThumbnail || hasCurriculum || removeCurriculum) {
          const upload = new FormData();
          upload.set(course ? 'edit' : 'course', new Blob([JSON.stringify(payload)], { type: 'application/json' }));
          if (hasThumbnail) upload.set('thumbnail', thumbnail);
          if (removeThumbnail) upload.set('removeThumbnail', 'true');
          if (hasCurriculum) upload.set('curriculum', curriculum);
          if (removeCurriculum) upload.set('removeCurriculum', 'true');
          saved = course ? await putForm<Course>(endpoint, upload) : await postForm<Course>(endpoint, upload);
        } else {
          saved = course ? await put<Course>(endpoint, payload) : await post<Course>(endpoint, payload);
        }
        location.assign(courseHref(saved, 'ADMIN'));
      }}>
        <div className="course-form-grid">
          <label>Course code<input name="code" defaultValue={course?.code} pattern={'[A-Za-z0-9][A-Za-z0-9_\\-]{1,23}'}
            minLength={2} maxLength={24} required /></label>
          <label>Course title<input name="title" defaultValue={course?.title} maxLength={160} required /></label>
          <label>Category<input name="category" defaultValue={course?.category} maxLength={80} required /></label>
          <label>Cover illustration<select name="cover" defaultValue={course?.cover ?? 'LEARNING'}>
            <option value="LEARNING">Learning</option><option value="CODE">Programming</option><option value="DATABASE">Database</option>
          </select></label>
          <label>Status<select name="status" defaultValue={course?.status ?? 'DRAFT'}>
            {course?.status !== 'PUBLISHED' && <option value="DRAFT">Draft</option>}
            <option value="PUBLISHED">Published</option>
          </select></label>
        </div>
        <label>Upload thumbnail (JPEG or PNG, up to 2 MB)<input name="thumbnail" type="file" accept="image/jpeg,image/png" /></label>
        {course?.customThumbnail && <label className="checkbox"><input type="checkbox" name="removeThumbnail" />
          Remove current thumbnail and use the cover illustration</label>}
        <label>Course curriculum (optional PDF, up to 2 MB)<input name="curriculum" type="file" accept=".pdf,application/pdf" /></label>
        {course?.hasCurriculum && <label className="checkbox"><input type="checkbox" name="removeCurriculum" />
          Remove current curriculum</label>}
        <label>Description<textarea name="description" defaultValue={course?.description} rows={5} maxLength={4000} required /></label>
        <label className="checkbox"><input type="checkbox" name="enrollmentOpen" defaultChecked={course?.enrollmentOpen ?? true} />
          Allow free enrollment when published</label>
        <fieldset id="certificate-eligibility">
          <legend>Certificate eligibility</legend>
          {course && !course.certificateCriteria && <label className="checkbox">
            <input type="checkbox" checked={configureCriteria} onChange={event => setConfigureCriteria(event.currentTarget.checked)} />
            Replace the existing certificate policy with percentage criteria
          </label>}
          <p>Enabled criteria count only when the course has matching content. Issuance is always manual.</p>
          {configureCriteria && (Object.entries(certificateCriteria) as [keyof Criteria, string][]).map(([key, label]) =>
            <CriterionField key={key} field={key} label={label} value={course?.certificateCriteria?.[key]} />)}
        </fieldset>
      </AuthForm>
      <a className="return-link" href={course ? courseHref(course, 'ADMIN') : '/admin/courses'}>Cancel</a>
    </section>
  </>;
}

function CriterionField({ field, label, value }: { field: string; label: string; value?: number | null }) {
  const [enabled, setEnabled] = useState(value != null);
  return <div className="course-form-grid">
    <label className="checkbox"><input name={field + 'Enabled'} type="checkbox" checked={enabled}
      onChange={event => setEnabled(event.currentTarget.checked)} />{label}</label>
    <label>Required % for {label.toLowerCase()}<input name={field} type="number" min={0} max={100}
      step={1} required={enabled} disabled={!enabled} defaultValue={value ?? undefined} /></label>
  </div>;
}

function Assignments({ course }: { course: Course }) {
  const path = `/admin/courses/${course.id}/teachers`;
  return <>
    <PageHeading title="Assign teachers" description={`${course.code} · ${course.title}`}>
      <a className="button-outline" href={courseHref(course, 'ADMIN')}>Back to course</a>
    </PageHeading>
    {course.status === 'ARCHIVED' ? <p className="workspace-panel">This course is archived.</p>
      : <Load<Assignment[]> endpoint={query(path, { after })}>{(rows) => <>
        {!rows.length ? <p className="workspace-panel">No teachers found. <a href="/admin/teachers/register">Register teacher</a></p>
          : <div className="workspace-panel table-scroll"><table className="workspace-table">
            <thead><tr><th scope="col">Teacher</th><th scope="col">Account status</th>
              <th scope="col">Assignment</th><th scope="col">Manage</th></tr></thead>
            <tbody>{rows.map((row) => <tr key={row.id}>
              <td>{row.name}</td><td>{humanStatus(row.status)}</td><td>{row.assigned ? 'Assigned' : 'Not assigned'}</td>
              <td><AuthForm label={row.assigned ? 'Revoke assignment' : 'Assign teacher'} onSubmit={async () => {
                if (row.assigned && !confirm(`Revoke access to this course for ${row.name}?`)) return;
                await put(`${path}/${row.id}`, { active: !row.assigned });
                location.reload();
              }} /></td>
            </tr>)}</tbody>
          </table></div>}
        <Paging previous={after !== '0' ? path : undefined}
          next={rows.length === 24 ? query(path, { after: String(rows.at(-1)!.id) }) : undefined} />
      </>}</Load>}
  </>;
}

function Roster({ course }: { course: Course }) {
  const path = `/teacher/courses/${course.id}/students`;
  return <>
    <PageHeading title="Course students" description={`${course.code} · ${course.title}`}>
      <a className="button-outline" href={courseHref(course, 'TEACHER')}>Back to course</a>
      {course.status === 'PUBLISHED' && <a className="button-outline" href={`/teacher/courses/${course.id}/analytics`}>Student analysis</a>}
    </PageHeading>
    <PeopleSearch path={path} />
    <Load<Person[]> endpoint={query(path, { after, q: search })}>{(rows) => <>
      <PeopleTable rows={rows} course={course.id} />
      <Paging previous={after !== '0' ? query(path, { q: search }) : undefined}
        next={rows.length === 24 ? query(path, { q: search, after: String(rows.at(-1)!.id) }) : undefined} />
    </>}</Load>
  </>;
}

function Students() {
  const path = '/admin/students';
  return <>
    <PageHeading title="Students" />
    <PeopleSearch path={path} admin />
    <Load<Person[]> endpoint={query(path, { after, q: search, status: accountStatus })}>{(rows) => <>
      <PeopleTable rows={rows} admin />
      <Paging previous={after !== '0' ? query(path, { q: search, status: accountStatus }) : undefined}
        next={rows.length === 24 ? query(path, { q: search, status: accountStatus, after: String(rows.at(-1)!.id) }) : undefined} />
    </>}</Load>
  </>;
}

function PeopleSearch({ path, admin }: { path: string; admin?: boolean }) {
  return <form className="catalog-filter" action={path} role="search">
      <label>Search by student name or email<input name="q" type="search" maxLength={160} defaultValue={search} /></label>
    {admin && <AccountStatusFilter />}
    <button type="submit">Search</button>
    {search && <a href={admin && accountStatus ? query(path, { status: accountStatus }) : path}>Clear search</a>}
  </form>;
}

function PeopleTable({ rows, admin = false, course }: { rows: Person[]; admin?: boolean; course?: number }) {
  if (!rows.length) return <p className="workspace-panel">No students found.</p>;
  return <div className="workspace-panel table-scroll"><table className="workspace-table">
    <thead><tr><th scope="col">Student</th><th scope="col">Email address</th>
      {admin && <th scope="col">Courses</th>}<th scope="col">Status</th></tr></thead>
    <tbody>{rows.map((row) => <tr key={row.id}>
      <td>{admin ? <a href={`/admin/students/${row.id}`}>{row.name}</a> : course
        ? <a href={`/teacher/courses/${course}/students/${row.id}/learning`}>{row.name}</a> : row.name}</td>
      <td>{row.email}</td>{admin && <td>{row.courseCount}</td>}
      <td><Pill tone={row.status === 'ACTIVE' ? 'positive' : ''}>{humanStatus(row.status)}</Pill></td>
    </tr>)}</tbody>
  </table></div>;
}

function EnrollmentTable({ items, showLearning }: { items: Enrollment[]; showLearning?: boolean }) {
  if (!items.length) return <p className="workspace-panel">No enrollments found.</p>;
  return <div className="workspace-panel table-scroll"><table className="workspace-table">
    <thead><tr><th scope="col">Student</th><th scope="col">Course</th><th scope="col">Enrolled</th>
      <th scope="col">Status</th><th scope="col">Manage</th></tr></thead>
    <tbody>{items.map((item) => <tr key={`${item.studentId}-${item.courseId}`}>
      <td><a href={`/admin/students/${item.studentId}`}>{item.studentName}</a></td>
      <td><a href={`/admin/courses/${item.courseId}`}>{item.courseTitle}</a></td>
      <td>{formatIndiaDate(item.enrolledAt)}</td><td><Pill>{humanStatus(item.status)}</Pill></td>
      <td>{showLearning && <a href={`/admin/courses/${item.courseId}/students/${item.studentId}/learning`}
        >Attendance, progress and certificate</a>}{['ACTIVE', 'REVOKED'].includes(item.status) && <AuthForm
        label={item.status === 'ACTIVE' ? 'Revoke access' : 'Restore access'} onSubmit={async () => {
          if (!confirm('Change this student’s course access?')) return;
          await put(`/admin/courses/${item.courseId}/enrollments/${item.studentId}`, { active: item.status === 'REVOKED' });
          location.reload();
        }} />}</td>
    </tr>)}</tbody>
  </table></div>;
}
