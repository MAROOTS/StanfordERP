import { ApiError } from '@/services/apiClient.js';

// Business rules the API reports with a stable code. These take priority over the status text.
const CODE_MESSAGES = {
    last_admin: 'That would leave the organization without an administrator. Assign the access to someone else first.',
    system_role: 'System roles are managed by the platform and cannot be changed.',
    role_in_use: 'That role is still assigned to members. Remove it from them first.',
    user_not_found: 'No active account exists with that email.',
    invalid_link: 'This link is invalid or has expired. Ask for a new one.',
    weak_password: 'Choose a stronger password: at least 12 characters, not your email, and not easy to guess.',
    already_registered: 'That email already has an account. Use Add member instead.',
    already_invited: 'That email already has a pending invitation. Resend or revoke it below.',
    rate_limited: 'Too many attempts. Please wait a minute and try again.',
    stale_version: 'Someone else changed this record while you were editing it. Close this window and reopen it to see the latest version.',
    invalid_tracking: 'Services cannot be tracked by batch or serial number.',
    insufficient_stock: 'There is not enough stock for that. Nothing was changed.',
    stock_reserved: 'Some of that stock is reserved for sales orders. Nothing was changed.',
    unit_cost_required: 'No cost is known for this product yet. Enter what each unit cost.',
    unit_cost_not_allowed: 'Only stock coming in has a cost. What goes out is valued at the average.',
    invalid_unit_cost: 'Enter a cost of zero or more, with at most 6 decimal places.',
    nothing_on_hand: 'There is none of this in stock any more, so there is nothing to revalue.',
    count_in_progress: 'That warehouse is already being counted. Finish or cancel that count first.',
    count_too_large: 'That is more than 5,000 products, batches and serial numbers. Count one category at a time.',
    count_empty: 'Nothing has been counted yet.',
    count_incomplete: 'Some products have not been counted yet.',
    count_outdated: 'Some of this stock was corrected after it was counted. Send the count back so those lines can be counted again. Nothing was changed.',
    self_count_approval: 'You took part in this count, so someone else has to approve it.',
    invalid_count: 'Enter what you counted: zero or more.',
    invalid_count_status: 'The count has moved on, so that is no longer possible. Reload the page to see its current status.',
    unknown_count_line: 'One of those lines does not need a cost, or was entered twice.',
    unknown_category: 'That category does not exist in this company.',
    not_reserved: 'Only stock reserved for this order can be shipped, and that is more than is reserved. Nothing was shipped.',
    unknown_customer: 'That customer does not exist in this company.',
    customer_archived: 'That customer is archived, so they cannot order.',
    unknown_price_list: 'That price list does not exist in this company.',
    price_list_archived: 'That price list is archived, so it cannot be given to a customer.',
    price_list_currency: 'The price list is in a different currency from the customer.',
    price_required: 'One of those products has no price on the customer\'s price list in this currency. Enter its price.',
    invalid_requested_date: 'The wanted-by date cannot be before the order date.',
    invalid_valid_until: 'A quotation has to be valid until today or later.',
    quote_expired: 'This quotation has expired. Revise it, then quote or confirm it again.',
    too_many_decimals: 'That quantity has more decimal places than this unit allows.',
    invalid_quantity: 'Enter a quantity greater than zero (adjustments may be negative).',
    lots_required: 'Say which batches or serial numbers these are.',
    lots_not_allowed: 'That product is not tracked by batch or serial number.',
    lots_mismatch: 'The batches or serial numbers do not add up to the quantity.',
    too_many_lots: 'At most 500 batches or serial numbers at a time. Split this into parts.',
    duplicate_lot: 'A batch or serial number is in the list twice.',
    invalid_lot_code: 'Batch and serial numbers are 1 to 60 plain letters, digits and signs.',
    invalid_lot_quantity: 'Each batch needs a quantity above zero. A serial number is exactly one unit.',
    lot_not_in_stock: 'There is not that much of one of those batches or serial numbers in this warehouse. Nothing was changed.',
    lot_expired: 'One of those batches has expired, so it cannot be shipped. Nothing was shipped.',
    lot_expiry_mismatch: 'That batch is on record with a different expiry date. Check the label, or correct the date under Stock.',
    lot_not_in_receipt: 'One of those batches or serial numbers did not come with this receipt.',
    serial_in_stock: 'One of those serial numbers is in stock already. Nothing was changed.',
    invalid_serial_count: 'A serial number is there or it is not: enter 1 or 0.',
    expiry_not_allowed: 'Only batches have an expiry date.',
    not_stockable: 'Services are not stocked.',
    product_archived: 'That product is archived, so it cannot be used here.',
    warehouse_archived: 'That warehouse is archived, so it cannot be used here.',
    unknown_product: 'That product does not exist in this company.',
    unknown_warehouse: 'That warehouse does not exist in this company.',
    note_required: 'Adjustments need a reason.',
    invalid_date: 'The date cannot be in the future.',
    same_warehouse: 'Choose two different warehouses.',
    idempotency_conflict: 'That request was already used with different details. Close this window and start again.',
    invalid_email: 'Enter a valid email address, or leave it blank.',
    invalid_phone: 'Enter a phone number using digits, spaces and + - ( ), or leave it blank.',
    invalid_tax_pin: 'A tax PIN is 5 to 20 letters and digits, or leave it blank.',
    invalid_currency: 'Currency is a 3-letter code such as KES, or leave it blank.',
    invalid_price: 'Enter a price of zero or more, with at most 6 decimal places.',
    invalid_tax: 'Tax is a percentage from 0 to 100.',
    invalid_tolerance: 'The tolerance is a percentage from 0 to 100, with at most 2 decimal places.',
    invalid_exchange_rate: 'Enter an exchange rate greater than zero.',
    exchange_rate_required: 'An order in a foreign currency needs an exchange rate.',
    invalid_expected_date: 'The expected delivery cannot be before the order date.',
    unknown_supplier: 'That supplier does not exist in this company.',
    supplier_archived: 'That supplier is archived, so it cannot be ordered from.',
    unknown_order_line: 'One of those lines is not part of this order, or was entered twice.',
    unknown_receipt_line: 'One of those lines is not part of this receipt, or was entered twice.',
    over_return: 'That is more than is left of this receipt. Nothing was changed.',
    wrong_warehouse: 'A correction applies to the warehouse that received the goods.',
    return_before_receipt: 'Goods cannot go back before they were received.',
    self_approval: 'You prepared or edited this order, so someone else has to approve it.',
    over_receipt: 'That is more than this order allows. Nothing was received.',
    invalid_order_status: 'The order has moved on, so that is no longer possible. Reload the page to see its current status.',
    invalid_status: 'That status is not valid.',
    already_member: 'That person is already a member of this organization.',
    cannot_grant: 'You can only grant permissions that you hold yourself.',
    cannot_manage: 'You cannot change a member who holds more access than you do.',
    unknown_permission: 'One of the selected permissions does not exist.',
    unknown_role: 'One of the selected roles does not exist.',
    duplicate: 'A record with that name or code already exists.',
};

export function describeError(err) {
    if (!(err instanceof ApiError)) {
        return 'Cannot reach the server. Check your connection and try again.';
    }
    if (err.code && CODE_MESSAGES[err.code]) return CODE_MESSAGES[err.code];
    switch (err.status) {
        case 400: return 'Some fields are invalid. Please check them and try again.';
        case 401: return 'Your session has expired. Please sign in again.';
        case 403: return 'You do not have permission to do that.';
        case 404: return 'That record was not found.';
        case 429: return 'Too many attempts. Please wait a minute and try again.';
        case 409: return 'That conflicts with an existing record.';
        case 422: return 'A referenced record is invalid.';
        default: return 'Something went wrong. Please try again.';
    }
}
