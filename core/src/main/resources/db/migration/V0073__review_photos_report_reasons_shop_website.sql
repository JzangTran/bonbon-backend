-- Photos on reviews, report reasons kept by the admins instead of fixed in code, and a shop's website
-- (customer shop details page, 2026-12-11).

-- up to five photos per review, in the order the customer added them; they go with the review
create table ordering.review_photos (
    review_id  uuid    not null references ordering.reviews (id) on delete cascade,
    position   integer not null check (position between 0 and 4),
    photo_key  text    not null check (char_length(photo_key) <= 300),
    primary key (review_id, position)
);

-- The reasons a customer or seller can pick when reporting content. "OTHER" (Khác) is not a row: it is always offered, last,
-- and needs a note. A reason applies to some kinds of content only; a reason taken out of use stays valid on old reports.
create table support.report_reasons (
    code        text        primary key check (code ~ '^[A-Z][A-Z0-9_]{1,39}$' and code <> 'OTHER'),
    label       text        not null check (char_length(label) between 1 and 120),
    applies_to  text[]      not null check (applies_to <@ array['SHOP', 'MESSAGE', 'REVIEW', 'REVIEW_RESPONSE'] and cardinality(applies_to) > 0),
    position    integer     not null default 0,
    active      boolean     not null default true,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now()
);

insert into support.report_reasons (code, label, applies_to, position) values
    ('OFFENSIVE', 'Nội dung xúc phạm, hận thù hoặc khiêu dâm', array['SHOP', 'MESSAGE', 'REVIEW', 'REVIEW_RESPONSE'], 1),
    ('SPAM', 'Thư rác hoặc quảng cáo', array['SHOP', 'MESSAGE', 'REVIEW', 'REVIEW_RESPONSE'], 2),
    ('FALSE_INFORMATION', 'Thông tin không liên quan hoặc sai lệch', array['SHOP', 'MESSAGE', 'REVIEW', 'REVIEW_RESPONSE'], 3),
    ('PERSONAL_INFO', 'Liên quan đến thông tin cá nhân hoặc bị hạn chế', array['SHOP', 'MESSAGE', 'REVIEW', 'REVIEW_RESPONSE'], 4),
    ('SCAM_OR_FRAUD', 'Lừa đảo, đòi trả tiền ngoài ứng dụng', array['SHOP', 'MESSAGE'], 5),
    ('INAPPROPRIATE_IMAGE', 'Hình ảnh không phù hợp', array['SHOP', 'MESSAGE'], 6);

alter table support.content_reports drop constraint content_reports_reason_code_check;
alter table support.content_reports add constraint content_reports_reason_code_check check (reason_code ~ '^[A-Z][A-Z0-9_]{1,39}$');

-- the shop's own web page or social page, shown on its details page
alter table marketplace.vendors add column website text check (website is null or char_length(website) <= 300);
