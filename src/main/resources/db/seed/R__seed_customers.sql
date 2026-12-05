-- Test customers for local development only (local profile loads db/seed, prod does not).
-- Repeatable: Flyway re-runs it when this file changes; ON CONFLICT keeps existing rows.
INSERT INTO customers (cif, full_name, national_id, mobile, date_of_birth, segment, preferred_language, enrollment_status, created_at, updated_at)
VALUES ('CIF-100245', 'Sara Mahmoud',         '29001011234567', '+201001234567', '1990-01-01', 'PREMIUM',  'AR', 'ENROLLED',     now(), now()),
       ('CIF-100311', 'Mai Hassan',           '29205051234568', '+201112345678', '1992-05-05', 'RETAIL',   'AR', 'ENROLLED',     now(), now()),
       ('CIF-100101', 'Ahmed Ali',            '28803031234569', '+201223456789', '1988-03-03', 'VIP',      'EN', 'ENROLLED',     now(), now()),
       ('CIF-100412', 'Omar Fathy Abdelrahman', '28711230145674', '+201015678901', '1987-11-23', 'BUSINESS', 'AR', 'ENROLLED',     now(), now()),
       ('CIF-100523', 'Nourhan Adel Mostafa', '29504170223865', '+201112678902', '1995-04-17', 'RETAIL',   'AR', 'ENROLLED',     now(), now()),
       ('CIF-100634', 'Youssef Sherif Hamdy', '30109082167452', '+201223678903', '2001-09-08', 'VIP',      'EN', 'ENROLLED',     now(), now()),
       ('CIF-100745', 'Menna Allah Samir Hassan', '29812300195127', '+201501678904', '1998-12-30', 'PREMIUM',  'AR', 'ENROLLED',     now(), now()),
       ('CIF-100856', 'Karim Nabil Abdelaziz', '27606140248391', '+201011678905', '1976-06-14', 'BUSINESS', 'EN', 'ENROLLED',     now(), now()),
       ('CIF-100967', 'Salma Tarek Mahmoud',  '28303222112086', '+201210678906', '1983-03-22', 'RETAIL',   'AR', 'ENROLLED',     now(), now()),
       ('CIF-101078', 'Hany Mohamed ElSayed', '26908050177538', '+201119678907', '1969-08-05', 'PREMIUM',  'AR', 'ENROLLED',     now(), now()),
       ('CIF-101189', 'Reem Ashraf Lotfy',    '30201190266443', '+201228678908', '2002-01-19', 'VIP',      'EN', 'ENROLLED',     now(), now()),
       ('CIF-101290', 'Mostafa Wael Fahmy',   '29107272133219', '+201502678909', '1991-07-27', 'BUSINESS', 'AR', 'NOT_ENROLLED', now(), now()),
       ('CIF-101401', 'Farah Hossam Zaki',    '28910110180705', '+201013678910', '1989-10-11', 'RETAIL',   'AR', 'SUSPENDED',    now(), now())
ON CONFLICT DO NOTHING;
