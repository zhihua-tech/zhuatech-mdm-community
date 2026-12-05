package cn.zhuatech.mdmstandard;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.zhuatech.mdmstandard.MdmException.*;
import static cn.zhuatech.mdmstandard.MdmStore.*;
import static cn.zhuatech.mdmstandard.MdmTypes.*;

/** 上海如静知华信息科技有限公司 · 部署授权、角色、数据域及会话管理。 */
@Service
public class AccessService implements ApplicationRunner {
    private static final long SESSION_MILLIS = 8L * 60 * 60 * 1000;
    private static final Set<String> ADDONS = Set.of("INGEST_API", "CHANGE_FEED");
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(11);
    private final String dummyHash = encoder.encode(id());
    private final SecureRandom random = new SecureRandom();
    private final MdmStore db;
    private final String initialPassword;
    private final Set<String> licensed;
    private long loginWindow;
    private int loginCount;

    public AccessService(MdmStore db, @Value("${mdm.bootstrap-password}") String initialPassword,
                         @Value("${mdm.addons}") String addons) {
        this.db = db;
        this.initialPassword = initialPassword;
        licensed = Arrays.stream(addons.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        require(ADDONS.containsAll(licensed), "存在无法识别的加购模块");
    }

    /** 首次启动必须显式注入密码；之后不使用环境变量覆盖账号。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments arguments) {
        db.lockWrites();
        if (db.count("SELECT COUNT(*) FROM mdm_account") == 0) {
            enforcePassword(initialPassword);
            db.jdbc.update("INSERT INTO mdm_account VALUES(?,?,?,?,?,?)",
                    "admin", encoder.encode(initialPassword), Role.ADMIN.name(), null, null, true);
        }
    }

    public Map<String, Boolean> addons() {
        return Map.of("INGEST_API", licensed.contains("INGEST_API"), "CHANGE_FEED", licensed.contains("CHANGE_FEED"));
    }

    void requireAddon(String code) {
        if (!licensed.contains(code)) {
            throw forbidden("当前部署未开通该模块");
        }
    }

    static void allow(Actor actor, Role... roles) {
        if (!Arrays.asList(roles).contains(actor.role())) {
            throw forbidden("当前角色没有操作权限");
        }
    }

    static String domain(Actor actor, String requested) {
        String code = code(requested, 40);
        if (actor.scope() != null && !actor.scope().equals(code)) {
            throw forbidden("当前账号无此数据域权限");
        }
        return code;
    }

    static void browserRole(Actor actor) {
        allow(actor, Role.ADMIN, Role.STEWARD, Role.REVIEWER, Role.READER);
    }

    /** 调用方已验证数据域；档案可读不等于原治理申请可读。 */
    static boolean canSeePublishedCase(Actor actor,String owner) {
        return actor.role()==Role.ADMIN || actor.role()==Role.REVIEWER ||
                (actor.role()==Role.STEWARD && actor.username().equals(owner));
    }

    public Map<String, Object> login(Login input) {
        throttleLogin();
        String who = input.username() == null ? "" : input.username().strip().toLowerCase(Locale.ROOT);
        String password = input.password();
        if (who.length() > 64 || password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw unauthenticated();
        }
        UserRow row = db.first("SELECT * FROM mdm_account WHERE username=?", (rs, n) ->
                new UserRow(new Actor(rs.getString("username"), Role.valueOf(rs.getString("role_code")),
                        rs.getString("domain_scope"), rs.getString("source_scope")), rs.getString("password_hash"), rs.getBoolean("enabled")), who);
        boolean matches = encoder.matches(password, row == null ? dummyHash : row.hash());
        if (row == null || !matches || !row.enabled()) {
            throw unauthenticated();
        }
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        long expires = now() + SESSION_MILLIS;
        db.jdbc.update("DELETE FROM mdm_session WHERE expires_at<=?", now());
        db.jdbc.update("INSERT INTO mdm_session(token_hash,username,expires_at) "
                + "SELECT ?,username,? FROM mdm_account WHERE username=? AND enabled=TRUE AND password_hash=?",
                digest(token), expires, who, row.hash());
        authenticate("Bearer " + token);
        return Map.of("token", token, "actor", row.actor(), "expiresAt", expires);
    }

    private synchronized void throttleLogin() {
        long minute = now() / 60_000;
        if (minute != loginWindow) {
            loginWindow = minute;
            loginCount = 0;
        }
        if (++loginCount > 30) {
            throw new MdmException(HttpStatus.TOO_MANY_REQUESTS, "登录请求过多，请稍后重试");
        }
    }

    Actor authenticate(String header) {
        String hash = tokenHash(header);
        Actor actor = db.first("""
                SELECT a.username,a.role_code,a.domain_scope,a.source_scope FROM mdm_session s
                JOIN mdm_account a ON a.username=s.username
                WHERE s.token_hash=? AND s.expires_at>? AND a.enabled=TRUE
                """, (rs, n) -> new Actor(rs.getString(1), Role.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4)), hash, now());
        if (actor == null) {
            throw unauthenticated();
        }
        return actor;
    }

    void logout(String header) {
        db.jdbc.update("DELETE FROM mdm_session WHERE token_hash=?", tokenHash(header));
    }

    private static String tokenHash(String header) {
        if (header == null || !header.matches("Bearer [A-Za-z0-9_-]{43}")) {
            throw unauthenticated();
        }
        return digest(header.substring(7));
    }

    static MdmException unauthenticated() {
        return new MdmException(HttpStatus.UNAUTHORIZED, "账号、密码或登录会话无效");
    }

    List<Map<String, Object>> accounts(Actor actor) {
        allow(actor, Role.ADMIN);
        return db.jdbc.queryForList("SELECT username,role_code,domain_scope,source_scope,enabled FROM mdm_account ORDER BY username LIMIT 1000");
    }

    @Transactional(rollbackFor = Exception.class)
    public void create(Actor actor, AccountInput input) {
        allow(actor, Role.ADMIN);
        String username = code(input.username(), 64).toLowerCase(Locale.ROOT);
        require(input.role() != null && input.role() != Role.ADMIN, "只允许新建业务或集成账号");
        enforcePassword(input.password());
        String scope = input.scope() == null || input.scope().isBlank() ? null : code(input.scope(), 40);
        if (input.role() == Role.INGEST || input.role() == Role.CONSUMER) {
            require(scope != null, "集成账号必须限定数据域");
            requireAddon(input.role() == Role.INGEST ? "INGEST_API" : "CHANGE_FEED");
        }
        String hash = encoder.encode(input.password());
        db.lockWrites();
        require(scope == null || db.count("SELECT COUNT(*) FROM mdm_model WHERE code=?", scope) == 1, "数据域不存在");
        String source = input.role() == Role.INGEST ? code(input.sourceScope(), 40) : null;
        require(source == null || db.count("SELECT COUNT(*) FROM mdm_source WHERE code=?", source) == 1, "来源不存在");
        require(db.count("SELECT COUNT(*) FROM mdm_account") < 1000, "已达到账号上限");
        conflict(db.count("SELECT COUNT(*) FROM mdm_account WHERE username=?", username) == 0, "账号已存在");
        db.jdbc.update("INSERT INTO mdm_account VALUES(?,?,?,?,?,?)", username, hash, input.role().name(), scope, source, true);
        db.audit(actor.username(), "ACCOUNT_CREATE", username, input.role().name());
    }

    @Transactional(rollbackFor = Exception.class)
    public void toggle(Actor actor, String who, Boolean enabled) {
        allow(actor, Role.ADMIN);
        require(enabled != null, "启停状态必填");
        String username = code(who, 64).toLowerCase(Locale.ROOT);
        require(!"admin".equals(username), "不能停用初始管理员");
        db.lockWrites();
        if (db.jdbc.update("UPDATE mdm_account SET enabled=? WHERE username=?", enabled, username) != 1) {
            throw missing("账号不存在");
        }
        db.jdbc.update("DELETE FROM mdm_session WHERE username=?", username);
        db.audit(actor.username(), "ACCOUNT_STATUS", username, enabled ? "启用" : "停用");
    }

    @Transactional(rollbackFor = Exception.class)
    public void password(Actor actor, PasswordChange input) {
        enforcePassword(input.newPassword());
        db.lockWrites();
        String hash = db.jdbc.queryForObject("SELECT password_hash FROM mdm_account WHERE username=?", String.class, actor.username());
        require(input.oldPassword() != null && input.oldPassword().getBytes(StandardCharsets.UTF_8).length <= 72
                && encoder.matches(input.oldPassword(), hash), "当前密码不正确");
        db.jdbc.update("UPDATE mdm_account SET password_hash=? WHERE username=?", encoder.encode(input.newPassword()), actor.username());
        db.jdbc.update("DELETE FROM mdm_session WHERE username=?", actor.username());
        db.audit(actor.username(), "PASSWORD_CHANGE", actor.username(), "撤销已有会话");
    }

    private static void enforcePassword(String value) {
        require(value != null && value.length() >= 12 && !value.isBlank()
                && value.getBytes(StandardCharsets.UTF_8).length <= 72, "密码至少12字符且不超过72个UTF-8字节");
    }

    private record UserRow(Actor actor, String hash, boolean enabled) { }
}
