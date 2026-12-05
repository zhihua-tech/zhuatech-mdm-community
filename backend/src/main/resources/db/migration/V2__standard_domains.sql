-- 上海如静知华信息科技有限公司 · 内置模型，不包含演示记录或账号
INSERT INTO mdm_model VALUES
('ORG','组织','[{"code":"TYPE","title":"组织类型","type":"CHOICE","required":true,"unique":false,"choices":["公司","部门","工厂"]},{"code":"PARENT","title":"上级组织编码","type":"REFERENCE","required":false,"unique":false,"referenceDomain":"ORG"}]'),
('SUPPLIER','供应商','[{"code":"REG_NO","title":"登记编号","type":"TEXT","required":true,"unique":true},{"code":"COUNTRY","title":"国家或地区","type":"TEXT","required":false,"unique":false}]'),
('CUSTOMER','客户','[{"code":"REG_NO","title":"登记编号","type":"TEXT","required":false,"unique":true},{"code":"ORG","title":"负责组织编码","type":"REFERENCE","required":false,"unique":false,"referenceDomain":"ORG"}]'),
('MATERIAL','物料','[{"code":"UNIT","title":"计量单位","type":"CHOICE","required":true,"unique":false,"choices":["件","套","千克","米","箱"]},{"code":"SPEC","title":"规格型号","type":"TEXT","required":false,"unique":false},{"code":"SUPPLIER","title":"首选供应商编码","type":"REFERENCE","required":false,"unique":false,"referenceDomain":"SUPPLIER"}]'),
('LOCATION','地点','[{"code":"ADDRESS","title":"地址","type":"TEXT","required":true,"unique":false},{"code":"ORG","title":"所属组织编码","type":"REFERENCE","required":true,"unique":false,"referenceDomain":"ORG"}]');
