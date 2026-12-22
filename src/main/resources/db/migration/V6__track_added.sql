-- When each file came into the library first, kept when the library is emptied and built anew: once the file is edited or
-- copied it does not tell it any more. Empty at first: the database does not know when the files were created, the next
-- scan of everything takes it from them.

create table track_added (
    url        varchar not null,
    added_time bigint not null,
    primary key (url)
);
