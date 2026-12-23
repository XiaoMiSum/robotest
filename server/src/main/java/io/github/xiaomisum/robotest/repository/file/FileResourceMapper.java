package io.github.xiaomisum.robotest.repository.file;

import io.github.xiaomisum.robotest.model.entity.file.FileResource;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import xyz.migoo.framework.mybatis.core.BaseMapperX;

import java.time.LocalDateTime;
import java.util.List;

public interface FileResourceMapper extends BaseMapperX<FileResource> {

    /** 待上传超时扫描（文件管理详设 5.3）：取创建时间早于 cutoff 的 pending / uploading 行，忽略逻辑删除。 */
    @Select("SELECT * FROM file_resource"
            + " WHERE is_deleted = FALSE AND status IN ('pending', 'uploading') AND created_at < #{cutoff}"
            + " ORDER BY created_at LIMIT #{limit}")
    List<FileResource> listExpiredUnfinished(@Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);
}
