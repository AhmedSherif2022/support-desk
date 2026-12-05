-- Staff login usernames must be two English names separated by "." or "_" (firstname.lastname).
-- Update the existing seeded users from their old single-word usernames to the new format.
UPDATE users SET username = 'mona.hassan', updated_at = now() WHERE username = 'mona';
UPDATE users SET username = 'youssef.waleed', updated_at = now() WHERE username = 'youssef';
UPDATE users SET username = 'nour.ibrahim', updated_at = now() WHERE username = 'nour';
