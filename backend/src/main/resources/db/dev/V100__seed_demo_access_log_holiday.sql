INSERT INTO attendance_holidays (holiday_date, display_name)
VALUES ('2099-06-17', 'デモ用の架空休日')
ON CONFLICT (holiday_date) DO UPDATE SET display_name = EXCLUDED.display_name;
