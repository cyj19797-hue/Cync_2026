-- Apply when school_notice does not already have a formatted_content column.
ALTER TABLE school_notice ADD COLUMN formatted_content VARCHAR(5000) NULL;
