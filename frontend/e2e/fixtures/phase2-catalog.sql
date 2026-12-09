-- Disposable browser-test database only, after Flyway V3.
INSERT INTO courses (code,title,description,category,cover,status,enrollment_open)
VALUES ('E2E-PHASE2','Browser Fixture Course','Test catalog data.','Testing','LEARNING','PUBLISHED',TRUE);
