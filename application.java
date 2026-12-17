package app;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication
@RestController
@RequestMapping("/api")
public class Application {
    record Login(String uid, String pass, String name) {}
    record Tx(long id, String type, double amt, String cat, String note, String date, String who) {}
    record Member(String name, String rel) {}
    record Data(String user, List<Tx> tx, List<Member> family, double goal, double saved, double limit) {}

    private final JdbcTemplate sql;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public Application(JdbcTemplate sql) { this.sql = sql; }

    public static void main(String[] args) { SpringApplication.run(Application.class, args); }

    private static ResponseStatusException error(HttpStatus status) { return new ResponseStatusException(status); }

    private String user(HttpSession session) {
        Object id = session.getAttribute("uid");
        if (id == null) throw error(HttpStatus.UNAUTHORIZED);
        return (String) id;
    }

    private void signIn(HttpServletRequest request, String uid) {
        request.getSession();
        request.changeSessionId();
        request.getSession().setAttribute("uid", uid);
    }

    @PostMapping("/register")
    public void register(@RequestBody Login in, HttpServletRequest request) {
        String uid = in.uid().trim().toLowerCase();
        if (uid.isEmpty() || in.pass().length() < 6 || in.name() == null || in.name().isBlank())
            throw error(HttpStatus.BAD_REQUEST);
        if (sql.queryForObject("SELECT COUNT(*) FROM users WHERE id=?", Integer.class, uid) > 0)
            throw error(HttpStatus.CONFLICT);
        sql.update("INSERT INTO users(id,name,password) VALUES(?,?,?)", uid, in.name().trim(), encoder.encode(in.pass()));
        signIn(request, uid);
    }

    @PostMapping("/login")
    public void login(@RequestBody Login in, HttpServletRequest request) {
        String uid = in.uid().trim().toLowerCase();
        List<String> hash = sql.queryForList("SELECT password FROM users WHERE id=?", String.class, uid);
        if (hash.isEmpty() || !encoder.matches(in.pass(), hash.get(0))) throw error(HttpStatus.UNAUTHORIZED);
        signIn(request, uid);
    }

    @PostMapping("/logout")
    public void logout(HttpSession session) { session.invalidate(); }

    @GetMapping("/data")
    public Data load(HttpSession session) {
        String uid = user(session);
        List<Tx> tx = sql.query("SELECT * FROM transactions WHERE user_id=?", (r, i) -> new Tx(r.getLong("id"),
                r.getString("type"), r.getDouble("amt"), r.getString("cat"), r.getString("note"),
                r.getString("tx_date"), r.getString("who")), uid);
        List<Member> family = sql.query("SELECT name,rel FROM family WHERE user_id=? ORDER BY row_id",
                (r, i) -> new Member(r.getString("name"), r.getString("rel")), uid);
        return sql.queryForObject("SELECT * FROM users WHERE id=?", (r, i) -> new Data(r.getString("name"), tx, family,
                r.getDouble("goal"), r.getDouble("saved"), r.getDouble("budget")), uid);
    }

    @PutMapping("/data")
    @Transactional
    public void save(@RequestBody Data d, HttpSession session) {
        String uid = user(session);
        sql.update("UPDATE users SET goal=?, saved=?, budget=? WHERE id=?", d.goal(), d.saved(), d.limit(), uid);
        sql.update("DELETE FROM transactions WHERE user_id=?", uid);
        sql.update("DELETE FROM family WHERE user_id=?", uid);
        for (Tx t : d.tx())
            sql.update("INSERT INTO transactions VALUES(?,?,?,?,?,?,?,?)", uid, t.id(), t.type(), t.amt(), t.cat(), t.note(), t.date(), t.who());
        for (Member m : d.family())
            sql.update("INSERT INTO family(user_id,name,rel) VALUES(?,?,?)", uid, m.name(), m.rel());
    }
}