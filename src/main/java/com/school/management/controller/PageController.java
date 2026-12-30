package com.school.management.controller;

import java.math.*;
import java.security.Principal;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import com.school.management.entity.*;
import com.school.management.repository.*;

@Controller
public class PageController {
    public record Result(String exam, String student, BigDecimal total, BigDecimal average, String grade) {}
    public record Bar(String label, String value, int pct) {}
    public record Balance(String fee, BigDecimal amount, BigDecimal paid, BigDecimal due) {}

    private final StudentRepository students;
    private final TeacherRepository teachers;
    private final SchoolClassRepository classes;
    private final SubjectRepository subjects;
    private final MarkRepository marks;
    private final FeeRepository fees;
    private final PaymentRepository payments;
    private final UserRepository users;
    private final AttendanceRepository attendance;
    private final PasswordEncoder encoder;

    public PageController(StudentRepository students, TeacherRepository teachers, SchoolClassRepository classes,
            SubjectRepository subjects, MarkRepository marks, FeeRepository fees, PaymentRepository payments,
            UserRepository users, PasswordEncoder encoder,
            AttendanceRepository attendance) {
        this.students = students; this.teachers = teachers; this.classes = classes; this.subjects = subjects;
        this.marks = marks; this.fees = fees; this.payments = payments; this.users = users; this.encoder = encoder;
        this.attendance = attendance;
    }

    @GetMapping("/login")
    public String login() { return "login"; }

    @GetMapping("/")
    @Transactional(readOnly = true)
    public String dashboard(Model model) {
        var counts = new LinkedHashMap<String, Long>();
        counts.put("Students", students.count());
        counts.put("Teachers", teachers.count());
        counts.put("Classes", classes.count());
        counts.put("Subjects", subjects.count());
        model.addAttribute("counts", counts);
        model.addAttribute("recent", students.findTop5ByOrderByRegisteredAtDesc());
        analytics(model);
        return "dashboard";
    }

    private void analytics(Model model) {
        var allStudents = students.findAll();
        var records = attendance.findAll();

        // Attendance: present and late both count as attended
        var byDate = records.stream().collect(Collectors.groupingBy(Attendance::getAttendanceDate, TreeMap::new, Collectors.toList()));
        var day = java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
        model.addAttribute("trend", byDate.entrySet().stream().skip(Math.max(0, byDate.size() - 10)).map(e -> {
            int p = percent(attended(e.getValue()), e.getValue().size());
            return new Bar(e.getKey().format(day), p + "%", p);
        }).toList());
        model.addAttribute("rate", percent(attended(records), records.size()));
        model.addAttribute("marked", records.size());
        model.addAttribute("statuses", Arrays.stream(AttendanceStatus.values()).map(s -> {
            long n = records.stream().filter(a -> a.getStatus() == s).count();
            return new Bar(s.name().charAt(0) + s.name().substring(1).toLowerCase(), String.valueOf(n), percent(n, records.size()));
        }).toList());

        model.addAttribute("enrolment", classes.findAll().stream().map(c -> {
            long n = allStudents.stream().filter(s -> s.getSchoolClass() != null && s.getSchoolClass().getId().equals(c.getId())).count();
            return new Bar(c.toString(), n + " / " + c.getCapacity(), Math.min(100, percent(n, c.getCapacity())));
        }).toList());
        model.addAttribute("genders", Arrays.stream(Gender.values()).map(g -> {
            long n = allStudents.stream().filter(s -> s.getGender() == g).count();
            return new Bar(g.name().charAt(0) + g.name().substring(1).toLowerCase(), String.valueOf(n), percent(n, allStudents.size()));
        }).toList());

        var scores = marks.findAll().stream().collect(Collectors.groupingBy(m -> m.getSubject().getId()));
        model.addAttribute("subjectScores", scores.values().stream().map(list -> {
            double avg = list.stream().mapToDouble(m -> m.getScore().doubleValue()).average().orElse(0);
            return new Bar(list.get(0).getSubject().getSubjectName(), String.format("%.1f", avg), (int) Math.round(avg));
        }).sorted(Comparator.comparingInt(Bar::pct).reversed()).toList());

        var paid = payments.findAll();
        BigDecimal billed = fees.findAll().stream().map(Fee::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collected = paid.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        model.addAttribute("billed", billed);
        model.addAttribute("collected", collected);
        model.addAttribute("outstanding", billed.subtract(collected));
        var months = java.util.stream.IntStream.iterate(5, i -> i >= 0, i -> i - 1)
                .mapToObj(i -> java.time.YearMonth.now().minusMonths(i)).toList();
        var sums = months.stream().map(m -> paid.stream()
                .filter(p -> java.time.YearMonth.from(p.getPaymentDate()).equals(m))
                .map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add)).toList();
        double max = sums.stream().mapToDouble(BigDecimal::doubleValue).max().orElse(0);
        var month = java.time.format.DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH);
        model.addAttribute("income", java.util.stream.IntStream.range(0, 6).mapToObj(i -> new Bar(
                months.get(i).format(month), sums.get(i).setScale(0, RoundingMode.HALF_UP).toPlainString(),
                max == 0 ? 0 : (int) Math.round(sums.get(i).doubleValue() * 100 / max))).toList());
    }

    private static long attended(List<Attendance> list) {
        return list.stream().filter(a -> a.getStatus() == AttendanceStatus.PRESENT || a.getStatus() == AttendanceStatus.LATE).count();
    }

    private static int percent(long part, long whole) {
        return whole == 0 ? 0 : (int) Math.round(part * 100.0 / whole);
    }

    @GetMapping("/reports")
    @Transactional(readOnly = true)
    public String reports(Model model) {
        var groups = marks.findAll().stream().collect(Collectors.groupingBy(
                m -> List.of(m.getExamination().getId(), m.getStudent().getId())));
        model.addAttribute("results", groups.values().stream().map(list -> {
            BigDecimal total = list.stream().map(Mark::getScore).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal avg = total.divide(BigDecimal.valueOf(list.size()), 2, RoundingMode.HALF_UP);
            double a = avg.doubleValue();
            String grade = a >= 90 ? "A" : a >= 80 ? "B" : a >= 70 ? "C" : a >= 60 ? "D" : a >= 50 ? "E" : "F";
            return new Result(list.get(0).getExamination().getExamName(), list.get(0).getStudent().getFullName(), total, avg, grade);
        }).toList());
        var all = payments.findAll();
        model.addAttribute("balances", fees.findAll().stream().map(f -> {
            BigDecimal paid = all.stream().filter(p -> p.getFee().getId().equals(f.getId()))
                    .map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new Balance(f.toString(), f.getAmount(), paid, f.getAmount().subtract(paid));
        }).toList());
        return "reports";
    }

    @GetMapping("/password")
    public String password() { return "password"; }

    @PostMapping("/password")
    public String changePassword(@RequestParam String current, @RequestParam String next, Principal principal) {
        User u = users.findByUsername(principal.getName()).orElseThrow();
        if (!encoder.matches(current, u.getPassword()) || next.length() < 8) return "redirect:/password?error";
        u.setPassword(encoder.encode(next));
        users.save(u);
        return "redirect:/password?ok";
    }
}
