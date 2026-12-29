package cn.casedelta;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import static cn.casedelta.Types.*;

/**
 * 只追加导入快照、自动实验和人工审核记录，保持跨轮次对照可追溯。
 * @author Codex
 * @since 2026-12-24
 */
@Mapper
interface ExperimentMapper {
    @Select("SELECT id, title FROM source_bundle ORDER BY CASE id WHEN 'dev' THEN 0 WHEN 'eval' THEN 1 ELSE 2 END, title")
    List<Source> findSources();

    @Select("SELECT payload FROM source_bundle WHERE id=#{id}")
    String findBundle(String id);

    @Insert("INSERT INTO source_bundle (id, title, payload) VALUES (#{id}, #{title}, #{payload})")
    void insertBundle(String id, String title, String payload);

    @org.apache.ibatis.annotations.Update("UPDATE source_bundle SET title=#{title} WHERE id=#{id}")
    void updateBundleTitle(String id, String title);

    @Insert("""
            INSERT INTO experiment_run (id, source_id, mode, state, created_at, added, covered, total, payload)
            VALUES (#{row.id}, #{row.sourceId}, #{row.mode}, #{row.state}, #{row.createdAt}, #{row.added},
                    #{row.covered}, #{row.total}, #{payload})
            """)
    void insertRun(History row, String payload);

    @Select("SELECT payload FROM experiment_run WHERE id=#{id}")
    String findRun(String id);

    @Select("""
            SELECT run.id, source.title, run.source_id, run.mode, run.state, run.created_at, run.added,
                   run.covered, run.total, CASE WHEN rev.run_id IS NULL THEN 0 ELSE 1 END AS reviewed
            FROM experiment_run run JOIN source_bundle source ON run.source_id=source.id
            LEFT JOIN case_review rev ON run.id=rev.run_id
            ORDER BY run.created_at DESC, run.id DESC
            """)
    List<History> findHistory();

    @Select("SELECT payload FROM case_review WHERE run_id=#{id}")
    String findReview(String id);

    @Insert("INSERT INTO case_review (run_id, payload) VALUES (#{id}, #{payload})")
    void insertReview(String id, String payload);
}
