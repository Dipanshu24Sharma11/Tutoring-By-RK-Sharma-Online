const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");

initializeApp();

exports.adminDeleteUser = onCall(async (request) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Sign in as an administrator.");
  const callerRef = getFirestore().collection("users").doc(request.auth.uid);
  const caller = await callerRef.get();
  const callerData = caller.data() || {};
  const isApproved = callerData.approved === true || callerData.status === "approved";
  if (!isApproved || callerData.role !== "admin") {
    throw new HttpsError("permission-denied", "Only an approved administrator can delete users.");
  }

  const uid = String(request.data && request.data.uid || "").trim();
  if (!uid) throw new HttpsError("invalid-argument", "A user ID is required.");
  if (uid === request.auth.uid) throw new HttpsError("failed-precondition", "You cannot delete your own administrator account.");

  // Remove the Firebase Authentication account first. If this fails, keep Firestore data intact.
  await getAuth().deleteUser(uid);

  const db = getFirestore();
  const batches = await db.collection("batches").get();
  let pending = db.batch();
  let writes = 0;
  const commits = [];
  for (const doc of batches.docs) {
    pending.update(doc.ref, {
      studentIds: FieldValue.arrayRemove(uid),
      teacherIds: FieldValue.arrayRemove(uid)
    });
    writes++;
    if (writes === 400) {
      commits.push(pending.commit());
      pending = db.batch();
      writes = 0;
    }
  }
  if (writes) commits.push(pending.commit());
  await Promise.all(commits);

  // Delete the profile and its nested attendance records.
  const userRef = db.collection("users").doc(uid);
  await db.recursiveDelete(userRef);
  return { success: true, uid };
});
