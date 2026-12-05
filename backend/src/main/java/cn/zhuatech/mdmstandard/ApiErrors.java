package cn.zhuatech.mdmstandard;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 上海如静知华信息科技有限公司 · 所有业务控制器使用同一错误契约，不暴露内部异常。 */
@RestControllerAdvice(basePackageClasses=MdmController.class)
public class ApiErrors {
    @ExceptionHandler(MdmException.class)
    public ResponseEntity<Map<String,Object>> business(MdmException error){
        return ResponseEntity.status(error.status()).body(Map.of("message",error.getMessage(),"issues",error.issues()));
    }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String,String>> unreadable(HttpMessageNotReadableException error){
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message","请求正文格式无效"));
    }
}
