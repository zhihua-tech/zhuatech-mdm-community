package cn.zhuatech.mdmstandard;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import static cn.zhuatech.mdmstandard.MdmException.require;

/** 上海如静知华信息科技有限公司 · 数据访问与统一规范化。 */
@Component
public class MdmStore {
    final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public MdmStore(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /**
     * 在事务中串行分配发布序号并校验唯一性、引用和跨表状态。
     * 读查询不取此锁；不允许在持锁期间访问网络。
     */
    void lockWrites() {
        jdbc.queryForObject("SELECT id FROM mdm_write_gate WHERE id=1 FOR UPDATE", Integer.class);
    }

    <T> T first(String sql, RowMapper<T> row, Object... args) {
        List<T> result = jdbc.query(sql, row, args);
        return result.isEmpty() ? null : result.getFirst();
    }

    long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    String json(Object value) {
        return mapper.writeValueAsString(value);
    }

    <T> T read(String value, TypeReference<T> type) {
        return mapper.readValue(value, type);
    }

    Map<String, String> values(String value) {
        return read(value, new TypeReference<>() { });
    }

    void audit(String who, String action, String id, String detail) {
        jdbc.update("INSERT INTO mdm_audit(username,action_code,object_id,detail,created_at) VALUES(?,?,?,?,?)",
                who, action, id, detail, now());
    }

    static String id() {
        return UUID.randomUUID().toString();
    }

    static long now() {
        return System.currentTimeMillis();
    }

    static String code(String value, int length) {
        require(value != null && value.length() <= length && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]*"),
                "编码只能包含字母、数字、点、下划线和短横线");
        return value.toUpperCase(Locale.ROOT);
    }

    static String required(String value, int length, String title) {
        require(value != null && !value.isBlank() && value.strip().length() <= length, title + "不能为空或超过" + length + "字");
        require(value.chars().noneMatch(Character::isISOControl), title + "不能包含控制字符");
        return value.strip();
    }

    static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Z}\\s]+", " ").strip();
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
