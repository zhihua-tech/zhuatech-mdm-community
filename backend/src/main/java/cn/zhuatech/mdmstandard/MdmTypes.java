package cn.zhuatech.mdmstandard;

import java.util.List;
import java.util.Map;

/** 上海如静知华信息科技有限公司 · 主数据协议与工作流类型。 */
public final class MdmTypes {
    private MdmTypes() {
    }

    public enum Role { ADMIN, STEWARD, REVIEWER, READER, INGEST, CONSUMER }
    public enum Operation { CREATE, UPDATE, RETIRE, MERGE, LINK_SOURCE, UNMERGE }
    public enum FieldType { TEXT, DECIMAL, DATE, CHOICE, REFERENCE }

    public record Actor(String username, Role role, String scope, String sourceScope) { }
    public record Login(String username, String password) { }
    public record AccountInput(String username, String password, Role role, String scope, String sourceScope) { }
    public record Enabled(Boolean enabled) { }
    public record PasswordChange(String oldPassword, String newPassword) { }
    public record Field(String code, String title, FieldType type, Boolean required,
                        Boolean unique, List<String> choices, String referenceDomain,
                        String minimum, String maximum, String authoritySource, List<String> fallbackSources) {
        public Field(String code,String title,FieldType type,Boolean required,Boolean unique,List<String> choices,
                     String referenceDomain,String minimum,String maximum) {
            this(code,title,type,required,unique,choices,referenceDomain,minimum,maximum,null,List.of());
        }
    }
    public record Model(String code, String title, List<Field> fields, Integer version, NameRule nameRule) { }
    public record ModelDraft(Model model, String reason, String token) { }
    public record Source(String code, String title) { }
    public record SourceKey(String source, String externalCode) { }
    public record SourceMatch(String code, String name, String status, int revision) { }
    public record Master(String id, String domain, String code, String name, String status,
                         int revision, Map<String, String> values, String mergedInto, long updatedAt) { }
    public record Usage(String domain, String domainTitle, String code, String name, String fieldCode) { }
    public record Proposal(String domain, String code, Operation operation, Map<String, String> values,
                           int baseRevision, String mergeCode, Integer mergeRevision, String reason, Integer modelVersion) {
        public Proposal(String domain, String code, Operation operation, Map<String,String> values, int baseRevision,
                        String mergeCode, Integer mergeRevision, String reason) {
            this(domain, code, operation, values, baseRevision, mergeCode, mergeRevision, reason, null);
        }
    }
    public record Change(String id, String domain, String code, Operation operation, String status,
                         Map<String, String> values, int baseRevision, String mergeCode, Integer mergeRevision,
                         String reason, String owner, String reviewer, String note, int revision, long updatedAt, int modelVersion) { }
    public record Decision(Integer revision, String note) { }
    public record Issue(String field, String severity, String message) { }
    public record Validation(Map<String, String> values, List<Issue> issues, List<Master> candidates) {
        boolean valid() {
            return issues.stream().noneMatch(issue -> "ERROR".equals(issue.severity()));
        }
    }
    public record BatchRow(String externalCode, String businessCode, Map<String, String> values) { }
    public record BatchInput(String source, String domain, String batchKey, List<BatchRow> rows, Boolean linkExisting, Integer modelVersion,Integer mappingVersion) { }
    public record BatchReceipt(String id, String source, String domain, String batchKey,
                               List<String> changeIds, boolean replay) { }
    public record IdentityHit(String code, int revision, List<String> fields, boolean consistent) { }
    public record BatchCheck(int row, String externalCode, String code, Operation operation,
                             List<Issue> issues, List<String> candidates, List<IdentityHit> identityHits,List<ChoiceMappings.Evidence> translations) { }
    public record BatchPreview(boolean ready, boolean replay, List<BatchCheck> rows,int mappingVersion) { }
    public record Publication(long eventId, String domain, String code, int revision, String status,
                              Map<String, String> values, String mergedInto, long createdAt, int modelVersion,
                              String changeId, String operation, String reversesChangeId) { }
    public record DuplicateGroup(String key,String name,long count) { }
    public record CursorItems<T>(List<T> items,String nextCursor) { }
    public record Page<T>(List<T> items, long total, int page, int size) { }
}
