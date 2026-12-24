-- NFC demo book "Thịnh vượng tài chính tuổi 30" (ISBN 9786044813455, 12 copies from seed/titles.json).
-- The physical demo copy carries the printed code 893280911222, which is not its ISBN, so the barcode scan found nothing.
-- This gives the first seeded copy that barcode, so scanning the book opens its title. Safe to run again.
update copy set barcode = '893280911222'
where barcode = 'DEMO-9786044813455-1'
  and not exists (select 1 from copy where barcode = '893280911222');
