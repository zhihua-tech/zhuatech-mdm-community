package cn.zhuatech.mdmstandard;

import java.util.List;
import static cn.zhuatech.mdmstandard.MdmStore.*;

/** 上海如静知华信息科技有限公司 · 名称匹配仅提供候选证据，不改变法定名称。 */
public enum NameRule {
    EXACT("normalized_name"), CN_COMPANY("org_name_key");
    final String column;
    NameRule(String column) {
        this.column=column;
    }
    String key(String name) {
        String value=normalized(name);
        if (this==CN_COMPANY) {
            for (String ending:List.of("股份有限公司","有限责任公司","有限公司")) {
                if (value.endsWith(ending)) {
                    String stem=value.substring(0,value.length()-ending.length()).strip();
                    if (stem.codePoints().filter(c->Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN).count()>=4) {
                        value=stem;
                    }
                    break;
                }
            }
        }
        return digest(value);
    }
}
