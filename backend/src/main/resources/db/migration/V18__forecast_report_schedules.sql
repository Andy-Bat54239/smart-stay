-- The occupancy forecast can be scheduled like the other reports.
ALTER TABLE report_schedule DROP CONSTRAINT report_schedule_report_check;
ALTER TABLE report_schedule ADD CONSTRAINT report_schedule_report_check CHECK (report IN ('PERFORMANCE', 'REVENUE', 'ARRIVALS', 'FORECAST'));
