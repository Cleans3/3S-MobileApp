-- Dev catalog: the foreign-language technical books carry the higher deposit and price.
update title set deposit_vnd = 100000, price_vnd = 400000
 where title in ('Clean Code', 'Introduction to Algorithms', 'The Pragmatic Programmer',
                 'Designing Data-Intensive Applications', 'Java Card Technology for Smart Cards', 'Applied Cryptography',
                 'Android Programming: The Big Nerd Ranch Guide');
