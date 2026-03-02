package org.openmrs.module.myfhir.api.translators;

import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.Dosage;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.MedicationRequest;
import org.hl7.fhir.r4.model.Quantity;
import org.hl7.fhir.r4.model.Reference;
import org.openmrs.Patient;
import org.openmrs.User;
import org.openmrs.module.mycashier.LignePrescription;
import org.openmrs.module.mycashier.MyDrug;
import org.openmrs.module.mycashier.MyDrugEmballage;
import org.openmrs.module.mycashier.Prescription;

public class PrescriptionToMedicationRequestTranslator {

	private static final String SYSTEM_LIGNE_PRESCRIPTION = "urn:cashier3:ligne-prescription";
	private static final String SYSTEM_PRESCRIPTION = "urn:cashier3:prescription";
	private static final String SYSTEM_CIP = "urn:cashier3:cip";
	private static final String SYSTEM_SNOMED_ROUTE = "http://snomed.info/sct";

	// Table de correspondance voie texte → code SNOMED CT
	private static final Map<String, String> ROUTE_CODE_MAP = new HashMap<String, String>();
	static {
		ROUTE_CODE_MAP.put("orale", "26643006");
		ROUTE_CODE_MAP.put("oral", "26643006");
		ROUTE_CODE_MAP.put("per os", "26643006");
		ROUTE_CODE_MAP.put("iv", "47625008");
		ROUTE_CODE_MAP.put("intraveineuse", "47625008");
		ROUTE_CODE_MAP.put("intra-veineuse", "47625008");
		ROUTE_CODE_MAP.put("im", "78421000");
		ROUTE_CODE_MAP.put("intramusculaire", "78421000");
		ROUTE_CODE_MAP.put("intra-musculaire", "78421000");
		ROUTE_CODE_MAP.put("sc", "34206005");
		ROUTE_CODE_MAP.put("sous-cutanee", "34206005");
		ROUTE_CODE_MAP.put("sous-cutanée", "34206005");
		ROUTE_CODE_MAP.put("sous cutanee", "34206005");
		ROUTE_CODE_MAP.put("sous cutanée", "34206005");
		ROUTE_CODE_MAP.put("rectale", "37161004");
		ROUTE_CODE_MAP.put("rectal", "37161004");
		ROUTE_CODE_MAP.put("cutanee", "6064005");
		ROUTE_CODE_MAP.put("cutanée", "6064005");
		ROUTE_CODE_MAP.put("topique", "6064005");
		ROUTE_CODE_MAP.put("nasale", "46713006");
		ROUTE_CODE_MAP.put("nasal", "46713006");
		ROUTE_CODE_MAP.put("inhalation", "18679011000001101");
		ROUTE_CODE_MAP.put("sublinguale", "37839007");
		ROUTE_CODE_MAP.put("sublingual", "37839007");
		ROUTE_CODE_MAP.put("ophtalmique", "54485002");
		ROUTE_CODE_MAP.put("oculaire", "54485002");
		ROUTE_CODE_MAP.put("auriculaire", "10547007");
		ROUTE_CODE_MAP.put("vaginale", "16857009");
		ROUTE_CODE_MAP.put("vaginal", "16857009");
	}

	// Table de correspondance voie code → display
	private static final Map<String, String> ROUTE_DISPLAY_MAP = new HashMap<String, String>();
	static {
		ROUTE_DISPLAY_MAP.put("26643006", "Oral");
		ROUTE_DISPLAY_MAP.put("47625008", "Intravenous");
		ROUTE_DISPLAY_MAP.put("78421000", "Intramuscular");
		ROUTE_DISPLAY_MAP.put("34206005", "Subcutaneous");
		ROUTE_DISPLAY_MAP.put("37161004", "Rectal");
		ROUTE_DISPLAY_MAP.put("6064005", "Topical");
		ROUTE_DISPLAY_MAP.put("46713006", "Nasal");
		ROUTE_DISPLAY_MAP.put("18679011000001101", "Inhalation");
		ROUTE_DISPLAY_MAP.put("37839007", "Sublingual");
		ROUTE_DISPLAY_MAP.put("54485002", "Ophthalmic");
		ROUTE_DISPLAY_MAP.put("10547007", "Auricular");
		ROUTE_DISPLAY_MAP.put("16857009", "Vaginal");
	}

	public MedicationRequest toFhirMedicationRequest(Prescription prescription, LignePrescription ligne) {
		if (prescription == null || ligne == null) {
			return null;
		}

		MedicationRequest mr = new MedicationRequest();

		// id: prescriptionUuid-ligneId
		mr.setId(prescription.getUuid() + "-" + ligne.getId());

		// identifier: identifiant unique de la ligne de prescription
		mr.addIdentifier(new Identifier()
				.setSystem(SYSTEM_LIGNE_PRESCRIPTION)
				.setValue(String.valueOf(ligne.getId())));

		// groupIdentifier: regroupe toutes les lignes d'une même ordonnance
		mr.setGroupIdentifier(new Identifier()
				.setSystem(SYSTEM_PRESCRIPTION)
				.setValue(String.valueOf(prescription.getId())));

		// status: draft / active / completed
		mr.setStatus(mapStatus(prescription));

		// intent: toujours "order"
		mr.setIntent(MedicationRequest.MedicationRequestIntent.ORDER);

		// authoredOn
		if (prescription.getDatePrescription() != null) {
			mr.setAuthoredOn(Date.from(
					prescription.getDatePrescription().atZone(ZoneId.systemDefault()).toInstant()));
		}

		// subject (patient)
		Patient patient = prescription.getPatient();
		if (patient != null) {
			Reference patientRef = new Reference("Patient/" + patient.getUuid());
			String display = buildPatientDisplay(patient);
			if (display != null) {
				patientRef.setDisplay(display);
			}
			mr.setSubject(patientRef);
		}

		// requester (prescripteur)
		User prescripteur = prescription.getPrescripteur();
		if (prescripteur != null) {
			Reference practitionerRef = new Reference("Practitioner/" + prescripteur.getUuid());
			String display = buildPractitionerDisplay(prescripteur);
			if (display != null) {
				practitionerRef.setDisplay(display);
			}
			mr.setRequester(practitionerRef);
		}

		// medication.concept
		CodeableConcept medicationConcept = buildMedicationConcept(ligne);
		mr.setMedication(medicationConcept);

		// dosageInstruction
		Dosage dosage = buildDosage(ligne);
		if (dosage != null) {
			mr.addDosageInstruction(dosage);
		}

		// dispenseRequest.quantity
		if (ligne.getQuantite() != null) {
			MedicationRequest.MedicationRequestDispenseRequestComponent dispenseRequest =
					new MedicationRequest.MedicationRequestDispenseRequestComponent();

			Quantity quantity = new Quantity().setValue(ligne.getQuantite());

			// Ajouter l'unité depuis MyDrug.unitePresentation si disponible
			MyDrugEmballage emballage = ligne.getMyDrugEmballage();
			if (emballage != null && emballage.getMyDrug() != null) {
				String unite = emballage.getMyDrug().getUnitePresentation();
				if (unite != null && !unite.isEmpty()) {
					quantity.setUnit(unite);
				}
			}

			dispenseRequest.setQuantity(quantity);
			mr.setDispenseRequest(dispenseRequest);
		}

		return mr;
	}

	/**
	 * Mapping du statut Cashier3 → FHIR MedicationRequestStatus
	 *
	 * isAdraft=1                          → DRAFT
	 * isAdraft=0 (ou null), validate=0    → ACTIVE
	 * validate=1                          → COMPLETED
	 */
	private MedicationRequest.MedicationRequestStatus mapStatus(Prescription prescription) {
		Integer isAdraft = prescription.getIsAdraft();
		Integer validate = prescription.getValidate();

		if (isAdraft != null && isAdraft == 1) {
			return MedicationRequest.MedicationRequestStatus.DRAFT;
		}
		if (validate != null && validate == 1) {
			return MedicationRequest.MedicationRequestStatus.COMPLETED;
		}
		return MedicationRequest.MedicationRequestStatus.ACTIVE;
	}

	/**
	 * Construction du CodeableConcept pour le médicament.
	 * - Médicament interne: coding CIP + text (DCI + dosage + forme)
	 * - Médicament externe: text uniquement (medExterneName)
	 */
	private CodeableConcept buildMedicationConcept(LignePrescription ligne) {
		CodeableConcept concept = new CodeableConcept();

		MyDrugEmballage emballage = ligne.getMyDrugEmballage();
		if (emballage != null && emballage.getMyDrug() != null) {
			MyDrug drug = emballage.getMyDrug();

			// Coding avec code CIP si disponible
			if (drug.getCip() != null && !drug.getCip().isEmpty()) {
				Coding coding = new Coding();
				coding.setSystem(SYSTEM_CIP);
				coding.setCode(drug.getCip());
				coding.setDisplay(drug.getName());
				concept.addCoding(coding);
			}

			// Text: DCI + dosage + forme
			StringBuilder text = new StringBuilder();
			if (drug.getDci() != null && !drug.getDci().isEmpty()) {
				text.append(drug.getDci());
			} else if (drug.getName() != null) {
				text.append(drug.getName());
			}
			if (drug.getDosage() != null && !drug.getDosage().isEmpty()) {
				text.append(" ").append(drug.getDosage());
			}
			if (drug.getForme() != null && !drug.getForme().isEmpty()) {
				text.append(" ").append(drug.getForme());
			}
			concept.setText(text.toString().trim());

		} else if (ligne.getMedExterneName() != null && !ligne.getMedExterneName().isEmpty()) {
			// Médicament externe: texte libre uniquement
			concept.setText(ligne.getMedExterneName());
		}

		return concept;
	}

	/**
	 * Construction du Dosage FHIR à partir de la posologie et voie Cashier3.
	 * - dosage.text = posologie (texte libre)
	 * - dosage.route = voie avec code SNOMED si correspondance trouvée
	 */
	private Dosage buildDosage(LignePrescription ligne) {
		Dosage dosage = new Dosage();
		boolean hasDosage = false;

		// Posologie en texte libre
		if (ligne.getPosologie() != null && !ligne.getPosologie().isEmpty()) {
			dosage.setText(ligne.getPosologie());
			hasDosage = true;
		}

		// Voie d'administration avec mapping SNOMED
		if (ligne.getVoie() != null && !ligne.getVoie().isEmpty()) {
			CodeableConcept route = new CodeableConcept();
			route.setText(ligne.getVoie());

			// Tenter le mapping vers un code SNOMED
			String voieLower = ligne.getVoie().trim().toLowerCase();
			String snomedCode = ROUTE_CODE_MAP.get(voieLower);
			if (snomedCode != null) {
				Coding routeCoding = new Coding();
				routeCoding.setSystem(SYSTEM_SNOMED_ROUTE);
				routeCoding.setCode(snomedCode);
				String display = ROUTE_DISPLAY_MAP.get(snomedCode);
				if (display != null) {
					routeCoding.setDisplay(display);
				}
				route.addCoding(routeCoding);
			}

			dosage.setRoute(route);
			hasDosage = true;
		}

		return hasDosage ? dosage : null;
	}

	private String buildPatientDisplay(Patient patient) {
		if (patient.getFamilyName() != null || patient.getGivenName() != null) {
			String family = patient.getFamilyName() != null ? patient.getFamilyName() : "";
			String given = patient.getGivenName() != null ? patient.getGivenName() : "";
			return (family + " " + given).trim();
		}
		return null;
	}

	private String buildPractitionerDisplay(User user) {
		if (user.getPerson() != null) {
			String family = user.getPerson().getFamilyName() != null ? user.getPerson().getFamilyName() : "";
			String given = user.getPerson().getGivenName() != null ? user.getPerson().getGivenName() : "";
			String name = (family + " " + given).trim();
			if (!name.isEmpty()) {
				return name;
			}
		}
		if (user.getUsername() != null) {
			return user.getUsername();
		}
		return null;
	}
}
