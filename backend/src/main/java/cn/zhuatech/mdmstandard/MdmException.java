package cn.zhuatech.mdmstandard;

import java.util.List;
import org.springframework.http.HttpStatus;
import static cn.zhuatech.mdmstandard.MdmTypes.Issue;

/** 上海如静知华信息科技有限公司 · 可安全显示的业务错误。 */
public class MdmException extends RuntimeException {
    private final HttpStatus status;
    private final List<Issue> issues;

    public MdmException(HttpStatus status, String message) {
        this(status, message, List.of());
    }

    public MdmException(HttpStatus status, String message, List<Issue> issues) {
        super(message);
        this.status = status;
        this.issues = List.copyOf(issues);
    }

    public HttpStatus status() {
        return status;
    }

    public List<Issue> issues() {
        return issues;
    }

    public static void require(boolean condition, String message) {
        if (!condition) {
            throw new MdmException(HttpStatus.BAD_REQUEST, message);
        }
    }

    public static void conflict(boolean condition, String message) {
        if (!condition) {
            throw new MdmException(HttpStatus.CONFLICT, message);
        }
    }

    public static MdmException missing(String message) {
        return new MdmException(HttpStatus.NOT_FOUND, message);
    }

    public static MdmException forbidden(String message) {
        return new MdmException(HttpStatus.FORBIDDEN, message);
    }
}
