package com.snykrewrite.dashboard.ingestion.domain;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Raw upload bytes live in their own table so upload listings never read them. */
@Repository
public class ReportContentStore {

    private final JdbcClient jdbc;

    public ReportContentStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void save(long uploadId, byte[] payload) {
        jdbc.sql("INSERT INTO report_upload_content (report_upload_id, payload) VALUES (?, ?)")
                .params(uploadId, payload)
                .update();
    }

    public Optional<byte[]> load(long uploadId) {
        return jdbc.sql("SELECT payload FROM report_upload_content WHERE report_upload_id = ?")
                .param(uploadId)
                .query(byte[].class)
                .optional();
    }
}
