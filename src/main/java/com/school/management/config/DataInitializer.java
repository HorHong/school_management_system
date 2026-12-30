package com.school.management.config;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import com.school.management.entity.*;
import com.school.management.repository.*;

@Component
public class DataInitializer implements CommandLineRunner {
    private final UserRepository users;
    private final TeacherRepository teachers;
    private final SchoolClassRepository classes;
    private final SubjectRepository subjects;
    private final StudentRepository students;
    private final PasswordEncoder encoder;

    public DataInitializer(UserRepository users, TeacherRepository teachers, SchoolClassRepository classes,
                           SubjectRepository subjects, StudentRepository students, PasswordEncoder encoder) {
        this.users = users; this.teachers = teachers; this.classes = classes;
        this.subjects = subjects; this.students = students; this.encoder = encoder;
    }

    @Override
    public void run(String... args) {
        if (users.count() > 0) return;
        account("admin", "Admin@123", Role.ADMIN);
        account("teacher", "Teacher@123", Role.TEACHER);
        Teacher t = new Teacher();
        t.setTeacherId("T001"); t.setFullName("Sok Dara"); t.setGender(Gender.MALE);
        t.setSalary(new BigDecimal("600.00"));
        teachers.save(t);
        SchoolClass c = new SchoolClass();
        c.setClassName("Grade 10A"); c.setCapacity(40); c.setAcademicYear("2026-2027"); c.setClassTeacher(t);
        classes.save(c);
        Subject s = new Subject();
        s.setSubjectName("Mathematics"); s.setSubjectCode("MATH10");
        subjects.save(s);
        Student st = new Student();
        st.setStudentId("S001"); st.setFullName("Chan Lina"); st.setGender(Gender.FEMALE);
        st.setDateOfBirth(LocalDate.of(2010, 5, 12)); st.setSchoolClass(c);
        students.save(st);
    }

    private void account(String name, String password, Role role) {
        User u = new User();
        u.setUsername(name); u.setPassword(encoder.encode(password)); u.setRole(role); u.setEnabled(true);
        users.save(u);
    }
}
