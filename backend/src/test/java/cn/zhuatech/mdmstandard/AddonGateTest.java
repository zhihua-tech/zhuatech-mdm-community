package cn.zhuatech.mdmstandard;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.zhuatech.mdmstandard.MdmTypes.Actor;
import cn.zhuatech.mdmstandard.MdmTypes.Role;

/** 上海如静知华信息科技有限公司 · 扩展能力不因角色高而绕过授权。 */
class AddonGateTest {
    @Test
    void deniesBothAddonsBeforeBusinessQueries() {
        Actor admin = new Actor("admin", Role.ADMIN, null, null);
        Actor machine = new Actor("source", Role.INGEST, "ORG", "ERP");
        IntegrationService integration = new IntegrationService(null, null, null, new AccessService(null, "", ""),null);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(MdmException.class,
                () -> integration.feed(admin, "ORG", 0, 20)).status());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(MdmException.class,
                () -> integration.ingest(machine, null, true)).status());
        DeliveryService delivery=new DeliveryService(null,new AccessService(null,"",""),integration);
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(MdmException.class,()->delivery.monitor(admin,"ORG",1)).status());
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(MdmException.class,()->delivery.poll(admin,"ORG",1)).status());
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(MdmException.class,()->delivery.reply(admin,"ORG",null)).status());
        InitialDelivery initial=new InitialDelivery(new AccessService(null,"",""),null,null,null);
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(MdmException.class,()->initial.poll(admin,"ORG",1)).status());
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(MdmException.class,()->initial.reply(admin,"ORG",null)).status());
    }
}
