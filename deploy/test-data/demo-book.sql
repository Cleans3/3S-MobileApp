-- NFC demo book "Thịnh vượng tài chính tuổi 30" (ISBN 9786044813455, 12 copies from seed/titles.json).
-- The physical copy has two barcodes: the ISBN, and the distributor code 8935280911222, which the scanner tends to pick up.
-- This gives the first seeded copy that code as its barcode, so scanning either barcode opens the title. Safe to run again.
update copy set barcode = '8935280911222'
where barcode in ('893280911222', 'DEMO-9786044813455-1')
  and not exists (select 1 from copy where barcode = '8935280911222');
