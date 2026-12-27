-- Existing assessments keep their original risk level and have no retrospective explanation.
ALTER TABLE triage_risk_record ADD COLUMN risk_details TEXT NULL;
