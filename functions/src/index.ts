import { setGlobalOptions } from "firebase-functions/v2";

setGlobalOptions({ region: "asia-south1" });

export { deleteUserAccount } from "./auth/deleteUserAccount";
export { askLuckyAssistant, askLuckyStream } from "./lucky/luckyProxy";
export {
  onHireMessageCreated,
  onHireRequestChanged,
  onManagedHireRequestChanged,
} from "./notifications/hireTrigger";
export {
  onPaymentStatusChanged,
  onSalaryRecordStatusChanged,
} from "./notifications/paymentTrigger";
export {
  acknowledgeHomeNotification,
  routeNotification,
} from "./notifications/routeNotification";
export {
  createWagePaymentOrder,
  refreshWagePaymentStatus,
  verifyWagePayment,
  wageRazorpayWebhook,
} from "./payments/wagePaymentService";
export { submitLabourReview } from "./reviews/reviewService";
export { claimManagedLabourProfile } from "./workers/claimManagedLabourProfile";
export { revealWorkerPhone } from "./workers/revealWorkerPhone";
