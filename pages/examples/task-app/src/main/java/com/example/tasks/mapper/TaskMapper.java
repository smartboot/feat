package com.example.tasks.mapper;

import com.example.tasks.model.Task;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface TaskMapper {
    @Select("SELECT id,title,completed FROM task_info WHERE owner_id=#{owner} ORDER BY id")
    List<Task> list(@Param("owner") String owner);

    @Select("SELECT id,title,completed FROM task_info WHERE owner_id=#{owner} AND id=#{id}")
    Task find(@Param("owner") String owner, @Param("id") String id);

    @Insert("INSERT INTO task_info(owner_id,id,title,completed) VALUES(#{owner},#{t.id},#{t.title},#{t.completed})")
    int insert(@Param("owner") String owner, @Param("t") Task task);

    @Update("UPDATE task_info SET title=#{t.title},completed=#{t.completed} WHERE owner_id=#{owner} AND id=#{t.id}")
    int update(@Param("owner") String owner, @Param("t") Task task);

    @Delete("DELETE FROM task_info WHERE owner_id=#{owner} AND id=#{id}")
    int delete(@Param("owner") String owner, @Param("id") String id);
}
