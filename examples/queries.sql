-- 1. Equality on the primary key: the clustering B+ tree wins
SELECT name, gpa FROM student WHERE id = 1234;

-- 2. Range on a secondary index: the index is slower than a linear scan
SELECT * FROM student WHERE year >= 3;

-- 3. Two conditions: one is used by an index, the other is checked on the fly
SELECT name FROM student WHERE dept_id = 7 AND gpa > 9.5;

-- 4. Two-table join
SELECT s.name, e.grade
FROM student s JOIN enrollment e ON s.id = e.student_id
WHERE e.grade = 10;

-- 5. Three tables with ORDER BY
SELECT s.name, c.title, e.grade
FROM student s, enrollment e, course c
WHERE s.id = e.student_id AND e.course_id = c.id AND c.credits = 8 AND s.year = 4
ORDER BY s.name;

-- 6. Four tables
SELECT s.name, d.name
FROM student s
JOIN department d ON s.dept_id = d.id
JOIN enrollment e ON e.student_id = s.id
JOIN course c ON c.id = e.course_id
WHERE c.dept_id = 3;

-- 7. Semantic error: unknown column
SELECT s.name FROM student s WHERE s.age > 20;

-- 8. Semantic error: ambiguous column
SELECT name FROM student s JOIN department d ON s.dept_id = d.id;

-- 9. Semantic error: wrong type
SELECT * FROM student WHERE year = 'fourth';

-- 10. Syntax error: missing FROM
SELECT name student WHERE id = 1;
