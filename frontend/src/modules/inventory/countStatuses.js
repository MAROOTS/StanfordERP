export const COUNT_STATUSES = {
    COUNTING: { label: 'Counting', tone: 'indigo' },
    SUBMITTED: { label: 'Waiting for approval', tone: 'amber' },
    POSTED: { label: 'Posted', tone: 'emerald' },
    CANCELLED: { label: 'Cancelled', tone: 'rose' },
};

// Why a line would stop the count from being posted, and what to do about it.
export const COUNT_PROBLEMS = {
    RECOUNT: { label: 'Count again', help: 'This stock was corrected after it was counted.' },
    SHORT: { label: 'Count again', help: 'More is missing than is left in stock now.' },
    RESERVED: { label: 'Reserved', help: 'What would be left does not cover the sales orders it is reserved for. Cancel or close one of them, or count again.' },
    IN_STOCK: { label: 'In stock already', help: 'The system has this serial number in stock. Transfer it here, or take it out where it is wrong, then count again.' },
    COST: { label: 'Cost needed', help: 'Nobody knows what this costs yet. The approver enters it.' },
};
