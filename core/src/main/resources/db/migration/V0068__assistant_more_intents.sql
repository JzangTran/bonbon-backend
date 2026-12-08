-- "Hỏi AI" tells three more kinds of question apart: how big a dish is, sensitive ones (answered with a fixed line, never the model)
-- and ones that have nothing to do with ordering.
alter table assistant.questions drop constraint questions_intent_check;
alter table assistant.questions add constraint questions_intent_check check (intent in ('GREETING', 'THANKS', 'GOODBYE', 'ABOUT',
    'HISTORY', 'MY_ORDER', 'SHOP_INFO', 'APP_HELP', 'DISH', 'DISH_SIZE', 'SENSITIVE', 'OFF_TOPIC', 'OTHER'));
