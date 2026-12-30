package com.school.management.controller;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.format.support.FormattingConversionService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.Validator;
import org.springframework.web.bind.ServletRequestDataBinder;
import org.springframework.web.bind.annotation.*;
import com.school.management.entity.*;
import com.school.management.repository.*;

/** One controller that handles add, view, search, edit and delete for every module. */
@Controller
@RequestMapping("/m/{key}")
public class CrudController {
    public record Module(String title, Class<?> type, JpaRepository<?, Long> repo, List<String> fields) {}
    public record Row(Object id, List<Object> cells) {}
    public record Input(String name, String label, boolean required, String type, Object value, Map<String, String> options) {}

    private final Map<String, Module> modules = new LinkedHashMap<>();
    private final FormattingConversionService conversion;
    private final Validator validator;
    private final FeeRepository fees;
    private final PaymentRepository payments;

    public CrudController(StudentRepository st, TeacherRepository te, SchoolClassRepository cl, SubjectRepository su,
            AttendanceRepository at, ExaminationRepository ex, MarkRepository ma, FeeRepository fe, PaymentRepository pa,
            @Qualifier("mvcConversionService") FormattingConversionService conversion,
            @Qualifier("mvcValidator") Validator validator) {
        this.conversion = conversion;
        this.validator = validator;
        this.fees = fe;
        this.payments = pa;
        add("students", "Students", Student.class, st, "studentId fullName gender dateOfBirth phone email address parentName parentPhone schoolClass");
        add("teachers", "Teachers", Teacher.class, te, "teacherId fullName gender phone email address qualification salary");
        add("classes", "Classes", SchoolClass.class, cl, "className capacity academicYear classTeacher");
        add("subjects", "Subjects", Subject.class, su, "subjectName subjectCode description");
        add("attendance", "Attendance", Attendance.class, at, "student attendanceDate status");
        add("examinations", "Examinations", Examination.class, ex, "examName examDate schoolClass");
        add("marks", "Marks", Mark.class, ma, "examination student subject score");
        add("fees", "Fees", Fee.class, fe, "student description amount dueDate status");
        add("payments", "Payments", Payment.class, pa, "fee amount paymentDate paymentMethod receiptNumber");
    }

    private void add(String key, String title, Class<?> type, JpaRepository<?, Long> repo, String fields) {
        modules.put(key, new Module(title, type, repo, List.of(fields.split(" "))));
    }

    @GetMapping
    public String list(@PathVariable String key, @RequestParam(defaultValue = "") String q,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        Module m = module(key);
        List<Row> rows = new ArrayList<>();
        for (Object e : m.repo().findAll()) {
            var bean = new BeanWrapperImpl(e);
            List<Object> cells = m.fields().stream().map(bean::getPropertyValue).toList();
            if (cells.toString().toLowerCase().contains(q.toLowerCase())) rows.add(new Row(bean.getPropertyValue("id"), cells));
        }
        int pages = Math.max(1, (rows.size() + 9) / 10);
        page = Math.max(0, Math.min(page, pages - 1));
        model.addAttribute("m", m);
        model.addAttribute("key", key);
        model.addAttribute("q", q);
        model.addAttribute("total", rows.size());
        model.addAttribute("labels", m.fields().stream().map(CrudController::label).toList());
        model.addAttribute("page", page);
        model.addAttribute("pages", pages);
        model.addAttribute("rows", rows.subList(page * 10, Math.min(rows.size(), page * 10 + 10)));
        return "list";
    }

    @GetMapping("/form")
    public String form(@PathVariable String key, @RequestParam(required = false) Long id, Model model) {
        return show(key, id, find(module(key), id), model);
    }

    @PostMapping("/save")
    public String save(@PathVariable String key, @RequestParam(required = false) Long id,
                       HttpServletRequest request, Model model) {
        Module m = module(key);
        Object entity = find(m, id);
        var binder = new ServletRequestDataBinder(entity);
        binder.setConversionService(conversion);
        binder.setValidator(validator);
        binder.setAllowedFields(editable(m).toArray(String[]::new));
        binder.bind(request);
        binder.validate();
        var result = binder.getBindingResult();
        if (result.hasErrors()) {
            model.addAttribute("errors", result.getFieldErrors().stream()
                    .map(f -> label(f.getField()) + ": " + (f.isBindingFailure() ? "enter a valid value" : f.getDefaultMessage())).toList());
            return show(key, id, entity, model);
        }
        if (entity instanceof Payment p && overpays(p)) {
            model.addAttribute("errors", List.of("Amount: this is more than the outstanding balance of the fee"));
            return show(key, id, entity, model);
        }
        try {
            repo(m).save(entity);
            refreshFeeStatus();
        } catch (DataIntegrityViolationException ex) {
            return "redirect:/m/" + key + "?duplicate";
        }
        return "redirect:/m/" + key + "?saved";
    }

    @PostMapping("/delete")
    public String delete(@PathVariable String key, @RequestParam Long id) {
        try {
            module(key).repo().deleteById(id);
            refreshFeeStatus();
        } catch (DataIntegrityViolationException ex) {
            return "redirect:/m/" + key + "?used";
        }
        return "redirect:/m/" + key + "?deleted";
    }

    private Module module(String key) {
        Module m = modules.get(key);
        if (m == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return m;
    }

    /** Fee status is calculated from payments, so it is not typed by hand. */
    private List<String> editable(Module m) {
        return m.fields().stream().filter(f -> !(m.type() == Fee.class && f.equals("status"))).toList();
    }

    private static String label(String field) {
        String s = field.replaceAll("([A-Z])", " $1").toLowerCase();
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).replace(" id", " ID");
    }

    private BigDecimal paid(Long feeId, Long exceptPaymentId) {
        return payments.findAll().stream()
                .filter(p -> p.getFee().getId().equals(feeId) && !Objects.equals(p.getId(), exceptPaymentId))
                .map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private boolean overpays(Payment p) {
        return paid(p.getFee().getId(), p.getId()).add(p.getAmount()).compareTo(p.getFee().getAmount()) > 0;
    }

    private void refreshFeeStatus() {
        for (Fee f : fees.findAll()) {
            BigDecimal sum = paid(f.getId(), null);
            f.setStatus(sum.signum() == 0 ? FeeStatus.UNPAID
                    : sum.compareTo(f.getAmount()) < 0 ? FeeStatus.PARTIAL : FeeStatus.PAID);
            fees.save(f);
        }
    }

    @SuppressWarnings("unchecked")
    private JpaRepository<Object, Long> repo(Module m) {
        return (JpaRepository<Object, Long>) m.repo();
    }

    private Object find(Module m, Long id) {
        if (id != null) return repo(m).findById(id).orElseThrow();
        try {
            return m.type().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String show(String key, Long id, Object entity, Model model) {
        Module m = module(key);
        var bean = new BeanWrapperImpl(entity);
        List<Input> inputs = new ArrayList<>();
        for (String name : editable(m)) {
            Class<?> t = bean.getPropertyType(name);
            Object value = bean.getPropertyValue(name);
            Map<String, String> options = new LinkedHashMap<>();
            String type = "text";
            if (t.isEnum()) {
                type = "select";
                for (Object c : t.getEnumConstants()) options.put(c.toString(), c.toString());
                if (value != null) value = value.toString();
            } else if (t.isAnnotationPresent(Entity.class)) {
                type = "select";
                for (Module other : modules.values()) {
                    if (other.type() != t) continue;
                    for (Object o : other.repo().findAll())
                        options.put(String.valueOf(new BeanWrapperImpl(o).getPropertyValue("id")), o.toString());
                }
                if (value != null) value = String.valueOf(new BeanWrapperImpl(value).getPropertyValue("id"));
            } else if (t == java.time.LocalDate.class) {
                type = "date";
            } else if (Number.class.isAssignableFrom(t)) {
                type = "number";
            }
            var field = bean.getPropertyTypeDescriptor(name);
            boolean required = field.hasAnnotation(NotNull.class) || field.hasAnnotation(NotBlank.class);
            inputs.add(new Input(name, label(name), required, type, value == null ? "" : value.toString(), options));
        }
        model.addAttribute("m", m);
        model.addAttribute("key", key);
        model.addAttribute("id", id);
        model.addAttribute("inputs", inputs);
        return "form";
    }
}
