// Standalone protected job. Set TARGET_ENV on the job, outside build parameters.
pipeline {
    agent any
    parameters {
        string(name: 'API_FOLDER', defaultValue: 'apis/billing/payments',
               description: 'Repository folder: apis/<domain>/<api>')
    }
    options { disableConcurrentBuilds(); timeout(time: 15, unit: 'MINUTES') }
    stages {
        stage('Resolve Environment') {
            steps {
                script {
                    def environmentName = env.TARGET_ENV
                    if (!(environmentName in ['dev','uat'])) error('Configure TARGET_ENV as dev or uat on this job')
                    if (!(params.API_FOLDER ==~ /apis\/[a-z0-9-]+\/[a-z0-9-]+/)) error('Invalid API folder')
                    def parts = params.API_FOLDER.tokenize('/')
                    env.API = "${parts[1]}-${parts[2]}"
                    if (!fileExists("${params.API_FOLDER}/openapi.yaml")) error('Missing API contract')
                    def target = readJSON(file:'pipelines/settings.json').targets[environmentName]
                    def declared = readYaml(file:"environments/nonprod/${environmentName}/target.yaml")
                    if (!target.token_credential || !target.control_plane || !target.konnect_addr ||
                        target.control_plane != declared.control_plane || target.konnect_addr != declared.konnect_addr) {
                        error('Configure matching trusted target and environment settings')
                    }
                    env.CONTROL_PLANE = target.control_plane
                    env.KONNECT_ADDR = target.konnect_addr
                    env.KONNECT_CREDENTIAL = target.token_credential
                }
            }
        }
        stage('Build Gateway Configuration') {
            steps {
                sh 'bash scripts/check.sh render "$API" "$TARGET_ENV" build/preview'
                archiveArtifacts artifacts:'build/preview/state.yaml', fingerprint:true
            }
        }
        stage('Preview Changes') {
            steps {
                withCredentials([string(credentialsId:env.KONNECT_CREDENTIAL,variable:'DECK_KONNECT_TOKEN')]) {
                    sh '''#!/usr/bin/env bash
                        set -eu
                        set +x
                        source scripts/use-deck.sh
                        umask 077
                        mkdir -p evidence/private
                        deck gateway diff build/preview/state.yaml --config pipelines/deck.yaml \
                          --konnect-addr "$KONNECT_ADDR" --konnect-control-plane-name "$CONTROL_PLANE" --json-output > evidence/private/plan.json
                        python3 scripts/release.py diff evidence/private/plan.json --allow-deletions
                        python3 scripts/evidence.py evidence/private evidence/public
                    '''
                }
                archiveArtifacts artifacts:'evidence/public/plan.json', fingerprint:true
            }
        }
    }
    post { always { deleteDir() } }
}
