package dev.aftersales;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface SmokeMapper {
    @Select("SELECT VERSION()")
    String version();

    @Select("SELECT DATABASE()")
    String currentDatabase();

    @Insert("INSERT INTO smoke_probe (id) VALUES (#{id})")
    int insertProbe(@Param("id") String id);

    @Select("SELECT COUNT(*) FROM smoke_probe WHERE id = #{id}")
    int countProbe(@Param("id") String id);
}
