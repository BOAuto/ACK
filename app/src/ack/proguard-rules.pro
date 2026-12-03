# ProGuard / R8 keep rules for BOS (Ack flavor) Gson-serialized models.
-keep class de.schliweb.makeacopy.ack.data.BosStore { *; }
-keep class de.schliweb.makeacopy.ack.data.BosSegment { *; }
-keep class de.schliweb.makeacopy.ack.data.BosUser { *; }
-keep class de.schliweb.makeacopy.ack.data.DeliveryTask { *; }
-keep class de.schliweb.makeacopy.ack.data.CourierPartner { *; }
-keep class de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser$ParsedOcrDocument { *; }
-keep class de.schliweb.makeacopy.ack.ui.warehouse.WarehouseAssignTabFragment$BatchDraft { *; }
