/*
 * Copyright 2026 easy-redis contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

'use strict';

// versions:set 2.18.0 has no newGroupId parameter. This narrowly scoped XML
// text rewrite complements that exact plugin invocation without reformatting
// POMs. Parent/dependency versions are updated for standalone Invoker POMs,
// which are not reactor modules and therefore are not reached by versions:set.
const fs = require('fs');
const path = require('path');

const root = process.argv[2];
const oldGroup = process.argv[3];
const newGroup = process.argv[4];
const oldVersion = process.argv[5];
const newVersion = process.argv[6];
if (!root || !oldGroup || !newGroup || !oldVersion || !newVersion) {
  console.error('Usage: set-release-group.js ROOT OLD_GROUP NEW_GROUP OLD_VERSION NEW_VERSION');
  process.exit(2);
}

const escapeRegExp = (value) => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const groupPattern = new RegExp(`(<groupId>\\s*)${escapeRegExp(oldGroup)}(\\s*</groupId>)`, 'g');
const versionPattern = new RegExp(`(<version>\\s*)${escapeRegExp(oldVersion)}(\\s*</version>)`, 'g');
const parentOrDependencyPattern = /<(parent|dependency)\b[^>]*>[\s\S]*?<\/\1>/g;
let groupChanges = 0;
let versionChanges = 0;
let filesChanged = 0;

function renameGroup(xml) {
  return xml.replace(groupPattern, (_match, start, end) => {
    groupChanges += 1;
    return `${start}${newGroup}${end}`;
  });
}

function collectPoms(directory, output) {
  const entries = fs.readdirSync(directory, { withFileTypes: true })
    .sort((left, right) => left.name.localeCompare(right.name));
  for (const entry of entries) {
    if (entry.name === '.git' || entry.name === 'target' || entry.name === 'node_modules') {
      continue;
    }
    const absolute = path.join(directory, entry.name);
    if (entry.isDirectory()) {
      collectPoms(absolute, output);
    } else if (entry.isFile() && entry.name === 'pom.xml') {
      output.push(absolute);
    }
  }
}

const poms = [];
collectPoms(root, poms);
for (const pom of poms) {
  const original = fs.readFileSync(pom, 'utf8');
  let updated = original.replace(parentOrDependencyPattern, (block) => {
    if (!block.match(new RegExp(`<groupId>\\s*${escapeRegExp(oldGroup)}\\s*</groupId>`))) {
      return block;
    }
    const renamed = renameGroup(block);
    return renamed.replace(versionPattern, (_match, start, end) => {
      versionChanges += 1;
      return `${start}${newVersion}${end}`;
    });
  });
  updated = renameGroup(updated);
  if (updated !== original) {
    fs.writeFileSync(pom, updated, 'utf8');
    filesChanged += 1;
  }
}

if (groupChanges === 0) {
  console.error(`No ${oldGroup} groupId references found under ${root}; refusing to continue.`);
  process.exit(1);
}
console.log(`Updated ${groupChanges} groupId and ${versionChanges} standalone parent/dependency version references in ${filesChanged} POMs.`);
